# 대화 지식 검색

`ConversationKnowledgeService`가 원문 검색·문맥 검색 문서 생성·원문 읽기·기존 장기기억 보관을 담당한다. owner와 viewer의 대화 정책은 각 대화 서비스에 유지한다.

## 저장·인덱싱

- `session_messages`: 화자별 원문을 보존하고 `USER: ...\nASSISTANT: ...` 전체를 임베딩한다.
- `conversation_search_documents`: 세션 안에서 같은 주제는 UPDATE, 다른 주제나 20쌍 경계에서는 INSERT한다. 직전 최대 3쌍은 해석 문맥으로 연결한다.
- `sources`: 원문 `message_id`, `CONTEXT`/`USER_ASSERTION` 역할, 원문 fingerprint를 보관한다. AI 발언은 사용자 사실이 아니다.
- 원문 변경 트리거는 세션 체크포인트를 갱신하고 문서를 무효화한다. 검색 시에도 모든 근거의 현재 등급·삭제 상태·fingerprint를 다시 검사한다.
- 5초마다 미처리 세션을 확인하고 최대 4개 세션을 처리한다. DB lease와 체크포인트로 중복 실행과 재시작을 처리한다. LLM 호출 중 업무 트랜잭션은 유지하지 않는다.
- 최초 과거 이력은 최대 20쌍 묶음으로 분할하고 원문 임베딩은 최대 32쌍씩 처리한다. 중단 후 완료한 원문 벡터와 구간 체크포인트를 재사용한다.
- 기존 `vector_store`는 유지한다. 과거 이력 전환은 원문 복사본을 동기화하며 기존 `memory:` ID·보관 시각을 보존한다. 신규 통합 검색은 현재 원문을 기준으로 중복 없이 읽고, 기존 장기기억 경로는 기능 플래그로 돌아갈 수 있다.

## 도구와 답변

기본 프롬프트는 최근 context와 summaries를 유지한다. 새 검색 경로에서는 최초 자동 RAG와 기억→프로필 강제 순서를 사용하지 않는다.

검색 조건은 실제 검색 도구가 요청됐을 때만 `SearchPlan`이 준비한다. generation 모델이 현재 질문과 해당 대화방의 최근 대화·요약을 확인해 문맥 보완 필요 여부를 판정한다. 완결된 질문은 모델이 재작성하지 않고 서버가 원문 그대로 검색에 사용한다. 프로필·말투·이전 검색 결과는 검색 계획 입력에 포함하지 않는다. 소유자 전체 대화방의 최신 100쌍 원문과 연결 문맥을 먼저 유사도로 검색하고, 세션 근거가 부족할 때만 기존 `vector_store`를 검색한다. 키워드 생성·검색은 활성 경로에서 사용하지 않으며, 관련 메소드·DAO·SQL은 보존한다. 기존 키워드 인자가 필요한 호출에는 빈 목록을 전달한다.

“또?”, “다른 건?”, “그 운동은 언제 시작했어?”처럼 대상·요청 의도가 생략됐을 때만 별도 생성 호출로 recent/summaries를 참조해 독립적인 검색 질문을 만든다. 서버는 참조 문맥 ID와 결과 형식을 검사한다. 예상 정답·이전 답변의 사례로 검색어를 확장하지 않으며, 문맥이 없거나 의미를 하나로 확정할 수 없으면 검색만 차단한다. 일반 답변 생성은 검색 계획의 성공·실패와 무관하게 recent/summaries 전체를 사용하며, 고정된 되묻기로 건너뛰거나 덮어쓰지 않는다. 별도 기록 검색이 꼭 필요한데 대상이 불명확한 경우에만 답변 모델이 대상을 되묻는다. 일반 판정 실패는 질문 원문과 빈 키워드로 대체하되, 이미 문맥 보완이 필요하다고 판정했거나 명백한 생략 질문이면 미해결 상태를 유지한다. 취소는 실패 대체로 우회하지 않는다.

소유자·대변인과 신규·기존 검색 경로 모두 같은 단계별 도구를 사용한다. 신규 검색을 사용할 수 없으면 세션 검색 도구 내부에서 최신 원문 벡터 검색으로 대체하고 장기기억을 자동으로 함께 조회하지 않는다. 일반 대화는 검색 계획 호출 없이 답하며, 검색 요청이 있으면 보완 필요 판정 1회, 후속 질문의 문맥 보완이 필요하면 생성 호출 1회가 추가된다. 추가 호출의 토큰과 시간은 기존 요청 집계에 포함한다. HTTP 계약과 DB 스키마 변경은 없다.

| 도구 | 역할 |
| --- | --- |
| `searchOwnerRecords` | 전체 소유자 대화방의 최신 원문 100쌍과 연결 문맥을 유사도로 검색 |
| `readConversation` | 검색된 원문과 앞뒤 문답 확인. 직전 문답 최소 1쌍, 앞뒤 최대 5쌍 |
| `requestLongTermMemory` | 세션 원문 확인 후에도 부족한 이유를 적어 장기기억 단계 전환 요청 |
| `searchLongTermMemory` | 허용된 단계에서 `vector_store`만 검색하고 현재 원문·등급·삭제 상태 재검사 |
| `searchViewerHistory` | 현재 viewer 본인의 대화방 검색 |
| `getAnalysisProfile` | 성향 추정용 요소 조회 |

질문당 최대 도구 호출 20회·탐색 120초를 공유한다. 캐시 응답과 장기기억 전환 요청도 20회에 포함하며 세션 단계·검색 횟수의 별도 제한은 없다. 모델 반복 루프도 20번의 도구 사용 라운드와 마지막 답변 라운드를 허용하고, 실제 도구 호출 횟수는 서버가 별도로 제한한다. 최초에는 장기기억 도구를 숨긴다. 세션 검색이 0건이면 자동으로 열고, 결과가 있으면 후보 문서·잘린 원문의 필요한 읽기를 수행한 뒤 근거 부족 사유로 전환을 요청한다. 본인 이력 검색은 소유자 세션 검색으로 계산하지 않는다. 동일 요청은 결과를 재사용하고 페이지 커서는 질문과 검색 조건에 종속한다. 인증 주체와 등급은 서버가 주입한다. `search_plan.mode`로 original/contextual/unresolved를 구분하고 `knowledge_session_summary`에서 최종 호출 수·검색 수·소요 시간을 확인한다.

문맥 문서의 `knowledge:` ID는 사실 근거가 아니다. 실제 문답을 읽고 원문 ID를 인용해야 한다. viewer 이력과 프로필은 소유자 사실로 인정하지 않는다. viewer의 사실·추론·불확실성 및 과거 출처 조회 계약은 유지한다.

owner는 Responses 도구 탐색에서 바로 최종 구조화 답변을 생성한다. 스트리밍은 SSE 본문을 버퍼링하지 않고 `assistant` 필드만 전달한다. 현재 세션의 원문도 일반 대화 검색에 사용할 수 있으며 정정·재생성에서는 이후 발언이 섞이지 않도록 현재 세션의 검색 자료를 입력에서 제외한다.

검색 결과는 사용자 발언 600자·assistant 발언 300자·문맥 문서 1,200자까지 발췌한다. 잘린 결과와 문맥 문서는 `requiresRead=true`이며 원문 조회 전에는 사실 근거가 아니다. `readConversation`은 전체 문답을 유지한다. 같은 메시지의 본문은 다음 모델 입력에 한 번만 제공하고, 나머지는 `referenceOnly=true`로 표시한다. owner 최종 내부 응답의 `selectedMessageIds`는 이번 요청에서 확인한 원문인지 검사한 뒤 클라이언트 응답에서 제거한다.

지식 검색을 사용할 수 없어도 owner/viewer는 같은 단계별 도구 순서를 유지한다. 검색 계획 결과가 일반 답변을 건너뛰거나 덮어쓰지 않는다. 실제 읽은 원문의 `contextIds`·`contextOf`·`position`을 보존해 인용된 짧은 대답의 직전 질문도 신뢰성 평가 입력에 함께 전달한다.

대변인의 신뢰성 평가 직전 서버가 직접 인용된 세션·장기기억 출처의 소유자·삭제 상태·현재 접근 등급을 다시 확인한다. 원문이 `USER_ASSERTION`으로 연결된 READY 문맥 문서에서 관련 원문 ID를 조회하며, 문서 전체 출처의 지문·등급·삭제 상태가 유효한 경우에만 실제 원문을 추가한다. 유사도 검색·재색인·추가 임베딩은 수행하지 않는다. 기존에 읽은 앞뒤 문답도 재검사해 유지한다. 문장별 `evaluationEvidenceIds`는 직접 인용 ID와 검증된 관련 원문 ID를 묶은 평가 전용 필드이며 답변의 직접 인용 ID는 바꾸지 않는다. 평가기는 이 묶음을 기준으로 판단하고 다른 문장의 근거를 임의로 옮겨 쓰지 않는다. 관련 원문은 provenance에도 보존해 기존 근거 조회 API에서 현재 권한으로 확인할 수 있다. `reliability_sources`와 `reliability_claim_evidence` 로그로 문서·원문·문장별 평가 묶음을 비교한다. 평가 자료 준비나 모델 판정 실패 시 기존처럼 신뢰성 평가 불가를 표시하며 기존 스냅샷으로 우회해 재평가하지 않는다.

## 로그와 측정

`req=12`, `call=34`는 프로세스 공통 원자적 증가 정수이며 서버 재시작 시 초기화한다. 내부 UUID·공급자 프로토콜 ID는 그대로 사용하되 포매터·Timing·HTTP 로그에는 출력하지 않는다. 업무상의 원문 ID·세션 ID·출처 ID는 보존한다. 비동기 음성 준비에는 동일한 요청 번호를 전달하고 종료 시 MDC를 복원한다.

`request event=usage usageScope=generation`은 해당 요청의 생성 모델 호출 사용량 합계다. 임베딩은 별도 호출 시간으로 측정하며 이 생성 토큰 합계에는 포함하지 않는다. 일부 생성 호출의 usage가 없으면 `usageComplete=false`, `missingUsageCalls`로 표시한다. `request event=first_text`는 요청 시작부터 첫 답변 텍스트까지의 서버 시간을 뜻한다. `knowledge_results`는 후보·고유 원문·중복 제거·선택 근거 수를 보여준다. 저장 시간은 임베딩 준비와 DB 트랜잭션을 분리하며, 음성 작업은 병렬 실행될 수 있어 시간을 단순 합산하지 않는다.

## 관리 명령

백엔드 디렉터리에서 실행한다. CLI는 웹 서버·자동 인덱싱을 끄고 종료한다. 접속 정보·원문은 관리 출력에 표시하지 않는다. 스키마 변경과 AI를 호출하는 이력 전환은 서로 다른 명령이다.

```powershell
.\gradlew.bat bootRun --args="--spring.main.web-application-type=none --knowledge.command=report --knowledge.index.enabled=false --spring.devtools.restart.enabled=false"
.\gradlew.bat bootRun --args="--spring.main.web-application-type=none --knowledge.command=migrate --knowledge.index.enabled=false --spring.devtools.restart.enabled=false"
.\gradlew.bat bootRun --args="--spring.main.web-application-type=none --knowledge.command=backfill --knowledge.index.enabled=false --spring.devtools.restart.enabled=false"
.\gradlew.bat bootRun --args="--spring.main.web-application-type=none --knowledge.command=verify --knowledge.index.enabled=false --spring.devtools.restart.enabled=false"
```

`smoke` 명령은 실제 AI를 사용해 생략된 과일 답변의 viewer 검색·원문 인용과 owner 검색·스트리밍을 검증한다. 검증용 원문·검색 문서·답변은 하나의 트랜잭션에서 롤백한다. 이 검증만을 위해 장시간 트랜잭션을 사용하며 일반 인덱싱은 해당하지 않는다.

관리 명령의 모델 로그를 줄이려면 `--logging.level.org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor=OFF`를 추가한다. 실패하면 CLI가 0이 아닌 코드로 종료한다.

## 전환과 복귀

- 신규 스키마는 `src/main/resources/db/knowledge-search.sql`을 사용한다. 스키마가 없으면 기존 검색 경로를 사용한다.
- `knowledge.search.enabled=false`는 기존 자동 RAG·도구 순서로 복귀한다.
- `knowledge.index.enabled=false`는 백그라운드 인덱싱만 중지한다. 원문 저장과 기존 검색은 유지된다.
- 전체 이력 대상은 활성 세션의 삭제되지 않은 비합성 원문이다. 문맥 생성 실패는 기존 대화를 삭제하지 않으며 체크포인트에 재시도 시각을 기록한다.
- 향후 `vector_store` 제거는 별도 마이그레이션이다. 원문 FK가 1:1이어도 기존 장기기억 ID·보관 시각·전용 메타데이터와 과거 답변의 `memory:` 출처 호환을 함께 보존해야 한다.

## 검증

자동 테스트는 도구 예산·커서·권한·문맥 구간 경계·원문 변경 무효화를 검증한다. DB 연동 테스트는 적용된 검색 스키마와 활성 회원이 필요하며 작성 데이터는 롤백한다. 테스트에서는 백그라운드 인덱싱을 끈다.

검색 성능은 후보를 먼저 제한하는 실행 계획과 실제 데이터에서 측정한다. HNSW 인덱스가 존재한다는 이유만으로 최근 100개만 거리 계산한다고 판단하지 않는다. 모델 판단의 정확도는 검색 정답률·잘못된 사실 생성·호출량·지연을 함께 관찰해야 한다.
