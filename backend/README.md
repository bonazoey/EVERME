# EVERME 백엔드

Java 21·Spring Boot 기반 API 서버입니다. 전체 구현 상태는 [루트 README](../README.md)를 참고합니다.

분석 refresh는 영속 백그라운드 작업으로 등록합니다. 신규 DB는 `db/sql/analysis-jobs.sql`, 기존 3개 테이블 버전을 적용한 DB는 `db/sql/analysis-jobs-merge-items.sql`을 서버 중지 후 수동 적용합니다. 계정별 실행 순서, 버튼을 통한 중단 작업 재개, 작업 상태 API와 양방향 도넛은 [분석·평가 작업](docs/ANALYSIS_JOBS.md)을 참고합니다.

대화의 원문·문맥 검색과 LLM 검색 도구는 `ConversationKnowledgeService`에서 처리합니다. 스키마 적용, 전체 이력 전환, 기능 플래그와 실제 AI 검증 명령은 [대화 지식 검색](docs/KNOWLEDGE_SEARCH.md)을 참고합니다. 기존 `vector_store`는 이번 전환에서도 유지합니다.

## 실행 준비

- JDK 21과 PostgreSQL·pgvector를 준비합니다. Gradle Wrapper를 사용합니다.
- `src/main/resources/application.properties`의 데이터소스를 실행 환경에 맞게 설정합니다. `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`로 덮어쓸 수 있습니다.
- `design/everme.sql`, `design/everme.dbml`, `design/everme.dbdiagram`은 스키마 참고 자료입니다. 실행 DB와 비교하고 필요한 변경만 적용합니다. 대화 메모리 테이블도 필요합니다.
- 벡터 저장소는 `session_messages`, `vector_store`를 사용합니다. 현재 1536차원이며 `initializeSchema(false)`로 자동 스키마 생성을 끕니다. 임베딩 모델 변경 시 차원 호환성을 확인합니다.

## 외부 서비스 설정

| 환경 변수 | 용도 |
| --- | --- |
| OPENAI_API_KEY | AI 응답·분석·임베딩·음성 호출 |
| JWT_SECRET_KEY | JWT 서명 키. HMAC 키 길이 요건을 충족해야 함 |
| MAIL_USERNAME, MAIL_PASSWORD | 이메일 확인·계정 메일용 SMTP 인증 |
| FRONTEND_URL | 프론트엔드 주소 |
| GOOGLE_CLIENT_ID, GOOGLE_CLIENT_SECRET, GOOGLE_REDIRECT_URI | Google OAuth |
| SESSION_COOKIE_SECURE | HTTPS 환경의 보안 쿠키 |
| AI_OPENAI_BASE_URL | AI API 주소 재정의 |
| AI_ANSWER_MODEL, AI_GENERATION_MODEL, AI_ANALYSIS_MODEL | 답변·생성·분석 모델 |
| AI_EMBEDDING_MODEL, AI_REALTIME_MODEL, AI_TRANSCRIPTION_MODEL | 임베딩·실시간 음성·음성 인식 모델 |

기본값과 reasoning 설정은 `application.properties`를 확인합니다. 모델명은 프로젝트 설정이며 현재 API 지원 여부를 보증하지 않습니다. 실제 호출 전 공식 사양과 계정 사용 권한을 확인합니다. 키·비밀번호는 문서나 커밋에 넣지 않습니다.

```powershell
.\gradlew.bat bootRun
```

기본 포트는 8080이며 일반 개발 실행은 기본 프로필을 사용합니다.

## 구조

| 도메인/패키지 | 역할 |
| --- | --- |
| member | 회원·인증·JWT·Google OAuth·계정 설정·복구 |
| conversation | 소유자·대변인 대화·메시지·문맥·음성·RAG·근거 |
| clone | 원문 분석·프로필·충분성 평가·영속 작업·대시보드 |
| access | 초대·개인/그룹 권한·접근 통제·접근 이력 |
| ai | AI 통신·모델 어댑터·출력 스키마 |
| conf, common, exception | Spring 설정·기술 공통 처리·공통 예외 |

도메인 안에 필요한 controller·service·dao·dto·entity·support·prompt를 둡니다. owner/viewer/auth/knowledge 하위 디렉터리나 단순 위임 클래스를 추가하지 않습니다. 기존 MemberController와 공유 SessionsDao·SessionMessagesDao·ContextDao를 유지합니다. 공통 ApiResponse는 common, ApiMemberContext는 member.support, CloneTools는 conversation.support에 있습니다. 테스트도 대상 도메인 패키지를 따릅니다.

SQL은 `src/main/resources/mybatis/mapper`에 있고 `mybatis_config.xml`에서 등록합니다. 분석 카탈로그는 `src/main/resources/analysis/catalog.json`입니다. 변경 시 [AGENTS.md](AGENTS.md)를 적용합니다.

## 주요 서비스와 경로

- `OwnerConversationService`: 대화 생성·저장, 기록·주제·정정·재생성 관리. 컨트롤러 기본 경로 `/api/owner`.
- `OwnerConversationService`는 dev의 대화·스트리밍·음성 처리를 유지하고 저장 후 문맥 동기화를 비동기로 수행합니다. 분석 작업은 버튼 요청으로만 등록합니다. 분석·평가와 수동 작업 등록은 `AnalysisJobService`가 처리합니다.
- `AnalysisService`: 대화 구간 분석, 프로필 조회·초기화·점수 병합·저장.
- `AssessmentService`: 작업에 저장된 입력으로 프로필 정보 충분성을 평가하고 전체·영역별 결과를 저장하며, 평가·통계·추천 질문을 조회합니다. 평가 시점은 `AnalysisJobService`가 최대 100쌍 단위로 정하고 마지막 20~99쌍도 평가하며, 20쌍 미만은 이월합니다. 평가 입력에는 반영 원문 ID를 보존하고, 이전 데이터에 전체 ID 기록이 없으면 마지막 평가 근거 ID 이후 원문을 신규로 취급합니다. 자세한 기준은 [분석·평가 작업](docs/ANALYSIS_JOBS.md)을 참고합니다.
- `AnalysisController`: `/api/analysis/jobs` 수동 갱신, `/api/analysis/domains/{domain}/elements` 영역별 요소 점수 조회.
- `CloneController`: `/api/clone` 대시보드 조회, `/api/viewer/clones` 이용 가능한 클론 목록 조회.
- `InvitationService`: `/api/invitation`, `/api/invitation/viewer` 등록·조회·수락·거절. 수락과 권한 부여는 같은 트랜잭션.
- `ConversationAccessService`: 활성 클론 권한·대화 참여자 확인.
- `ViewerConversationService`: `/api/viewer` 시작·이력·질문·출처 조회, 제목 변경·대화/메시지 논리 삭제·저장 답변 SSE·요약/최근 문맥 조회. 음성 업로드는 기존 `VoiceService`를 재사용합니다.
- `MemoryService`, `CloneTools`: 소유자·이용자 범위와 접근 등급에 따른 검색·도구 조회.
- `JwtService`, `ApiMemberContext`: JWT 서명·만료, 활성 로그인 세션·회원 확인.

권한·그룹 관리와 접근 이력 API를 제공합니다. 대변인 저장 답변 SSE·근거·음성은 현재 클론 권한과 답변 공개 등급을 확인합니다. 제목·삭제·요약은 인증된 본인 대화 범위에서 처리하며, 권한 하향만으로 기존 요약을 제거하지 않습니다. 요약/최근 문맥은 소유자와 같은 최근 20쌍 및 이전 20쌍 단위 요약(최신 5개) 구조를 사용합니다. 메시지 삭제 시 파생 요약을 무효화하고 남은 원문으로 다시 구성합니다.

## 대화 서비스 변경 이력

- `791c3ea` (2026-12-01): `OwnerDialogueService`를 삭제하고 `OwnerConversationService`에 통합.
- `04ff31e` (2026-12-02): 대화 기능·대시보드 병합에서 분석·평가 조율을 `OwnerDialogueService`로 다시 분리. 이후 영속 작업 등록으로 전환하면서 미사용 위임 서비스는 제거했습니다.

## 검증

```powershell
.\gradlew.bat test --console=plain
```

2026-12-03 점검에서 컴파일·테스트 4개가 통과했습니다. 컨텍스트 로딩 1개와 `MapperCompatibilityTests`의 회원 `information` 조회·문맥 요약 엔티티 매핑 검증 2개입니다. 추가로 로컬 HTTP 서버를 이용해 재시도 대기 중 인터럽트가 추가 요청을 막는지 검증합니다. 매퍼 검증은 설정된 PostgreSQL에 읽기 전용 SELECT를 실행하므로 DB 연결이 필요합니다. 실제 AI 호출은 수행하지 않습니다. 개별 기능·권한·동시성 회귀 테스트는 추가 보완이 필요합니다.

## 아키텍처 정리

- 회원 정보 조회는 `member.information`을 사용합니다. 일반 가입 시 초기 저장하며, 대화 분석에 따른 자동 갱신은 아직 없습니다.
- 문맥은 Spring AI의 `Message`로, 문맥 요약은 MyBatis의 `ContextSummaries`로 조회합니다.
- 미사용 실험용 회원 생성·결과 DTO·엔티티·메소드·SQL·프롬프트와 실행 스크립트를 제거했습니다.
- 과거 실험 자료는 `legacy/`에 보관합니다. 일반 소스·매퍼 설정과 연결되지 않으며 실행 스크립트는 제공하지 않습니다.
- 기존 데이터에 남은 `synthetic` 표시는 검색 제외 조건으로 유지합니다.
- AI 호출 중단은 기존 취소 플래그와 작업 스레드 인터럽트를 사용합니다. HTTP 재시도 전과 대기 중에도 인터럽트를 확인합니다.

## 후속 구조 정리 제안

`MemberDataService`의 명시적 기억 저장·출처 복원·커밋 후 작업 등록·AI 병합·조건부 저장·작업 큐 종료를 `RequestedMemoryService`로 옮기는 방안을 권장합니다. 회원 조회·잠금, 소유자 세션 확인, 음성 설정과 시퀀스 조회는 기존 서비스에 둡니다. 소유자 대화가 새 서비스를 직접 주입받고, 커밋 후 실행·스냅샷 비교 후 저장 조건을 유지하며 상위 대화 서비스를 역참조하지 않습니다. 이번 변경에서는 이 분리를 구현하지 않았습니다.

## 메소드명·경로 정리

메소드는 조회(get), 검색(search), 생성·등록(create/register), 변경·저장(update/save), 검증(require/validate)을 구분합니다. DAO 메소드와 XML statement ID는 동일하게 유지합니다. 모델에 노출하는 도구 이름과 외부 인터페이스 메소드명은 유지했습니다.

접근 이력은 `/api/access/history`, 변경사항 일괄 저장은 `/api/access/changes`, 개인·그룹 등급 변경은 `.../level`입니다. 음성 입력은 업로드 없이 `/api/owner/voice-input`·`/api/viewer/voice-input` 실시간 연결에서 전사하며, 요약·최근 문맥은 `/api/viewer/{conversationId}/context`입니다. Google 연동은 `/api/member/oauth/google/connection`에서 GET·POST·DELETE로 구분하며, 해제 요청의 비밀번호는 DELETE 본문으로 받습니다. 분석은 `/api/analysis/jobs`로 등록하고 `/api/analysis/jobs/{jobId}/events`로 진행 상태를 구독합니다.
