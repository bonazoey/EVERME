<div align="center">

<img src="../../frontend/public/everme_logo.svg" width="96" alt="EVERME 로고" />

# EVERME Scenario 03 · 추억

**나를 이어가는 대화**

<img alt="PostgreSQL" src="https://img.shields.io/badge/PostgreSQL-4169E1?style=flat-square&logo=postgresql&logoColor=white" />
<img alt="허구 시연 데이터" src="https://img.shields.io/badge/%ED%97%88%EA%B5%AC%20%EC%8B%9C%EC%97%B0%20%EB%8D%B0%EC%9D%B4%ED%84%B0-4C7059?style=flat-square" />

[통합 시연](DEMO_SCENARIOS.md) · [프로젝트 소개](../../README.md)

</div>

## 📝 소개와 자료 범위

이 문서의 적재 수치와 조회는 기본 SQL 5,000쌍만 대상으로 한다. 추가 자료는 [추가 SQL](sql/scenario-03-memorial-supplement-2000.sql)의 20세션·2,000쌍이며 시나리오 ID는 memorial-seoyeon-supplement-2000-v1이다. 전체 설계량은 70세션·7,000쌍이며 실제 적재 완료를 뜻하지 않는다. 추가 기록 날짜는 2026-10-26~2026-12-22인 허구 시나리오 시간이다.

발표용 질문은 [통합 시연](DEMO_SCENARIOS.md)을 참고한다. 모든 원문은 생전 기록이며 사망 이후 사건·유품 배분·사후 권한을 새 사실로 만들지 않는다.

대상은 기존 테스트 회원 `c@c.com`의 가상 인물 박서연이다. `sql/scenario-03-memorial-5000.sql`은 50세션에 각 100쌍, 총 5,000쌍의 사용자·assistant 대화를 저장하는 수동 실행용 SQL이다.

## 🎬 시나리오 구성

서연은 1981년생 도서관 독서 프로그램 담당자다. 남편 김도윤, 2010년생 딸 김유나, 생존한 부모, 언니 박지연, 친구 한수경과의 일상을 기록한다. 사망은 모든 대화 이후의 시연 설정이며 기록 속 서연은 미래의 사망을 알지 못한다. 사망 원인은 설정하지 않는다.

| 세션 | 주제 |
|---:|---|
| 1~5 | 자기소개, 출근길, 가족 저녁, 주말 아침, 사과를 좋아하는 음식 취향 |
| 6~10 | 음악, 혼자 쉬는 시간, 사진 정리, 친구 연락, 배우자 생일 준비 |
| 11~15 | 어린 시절 동네, 부모와 추억, 서운했던 일, 달라진 이해, 가족에게 배운 습관 |
| 16~20 | 배우자와 첫 만남, 생활 차이, 연락 누락으로 다툰 저녁, 화해 회상, 감사 |
| 21~25 | 어린 딸의 장화, 귀가 갈등, 동아리 선택, 발표회에 늦은 기억, 아이에게 바라는 삶 |
| 26~30 | 강릉 여행 계획, 실제 여행, 여행의 작은 순간, 다음 여행 후보, 동네 산책 |
| 31~35 | 파란 머그잔, 물건 정리, 사진을 남기는 이유, 사진 공유 선호, 사적 이야기의 범위 |
| 36~40 | 직장 실수, 쉬고 싶은 시기, 그림자 사진 취미, 귤로 바뀐 취향, 배우자에게 했던 말의 정정 |
| 41~45 | 친구의 이모 부고, 위로받는 방식, 가정적 추모 취향, 정하지 않은 사후 문제, 일상적 감사 문자 |
| 46~50 | 전해 들은 퇴사 이야기, 이사 날짜 착오 정정, 미실현 전시 계획, 가족 저녁, 평범한 주말 준비 |

세션 날짜는 2026년 1월 2일부터 6일 간격이다. 26번은 6월 첫 주말 여행의 계획, 27번은 실제 여행 후 기록이다. 19번 제목의 ‘다음 날’은 오늘 날짜가 아니라 앞서 있었던 갈등 다음 날을 회상하는 뜻이다. 대화 안의 경험 시점과 원문 저장 시점을 구분한다.

25쌍씩 생성하면서 직전 15쌍과 누적 사건 메모를 이어받는다. 같은 문답 패턴을 펼치는 SQL 템플릿 대신 완성된 문답을 VALUES에 직접 담는다. 생성에는 실제 LLM 비용이 들었으며, 완성된 SQL을 적재할 때 대화를 다시 생성하지 않는다. LLM 생성 허구 자료이며 사람의 전수 검수나 시연 정답률 평가를 대체하지 않는다.

## 🚀 실행과 인덱싱

1. 기존 DB 스키마·지식 검색 스키마와 활성 회원 `c@c.com`이 있는지 확인한다. 계정·스키마 생성은 이 파일의 범위가 아니다.
2. 비용 발생 시점을 제어하려면 SQL 실행 전에 백엔드의 `knowledge.index.enabled=false`로 자동 인덱싱을 중지한다.
3. SQL 전체를 스크립트로 한 번 실행한다. 트랜잭션 안에서 50세션·5,000쌍을 검사하며 동일 시나리오 재실행은 오류로 중단한다. 오류 시 해당 연결에서 `ROLLBACK;` 후 원인을 확인한다. 기존 자료를 자동 삭제하거나 덮어쓰지 않는다.
4. 원문은 `session_messages`에 L4·pending으로 저장된다. 프로필 분석·평가·대화 요약은 실행하지 않는다.
5. `knowledge.index.enabled=true`인 백엔드가 실행되면 인덱서가 원문 임베딩과 `conversation_search_documents`의 문맥 문장·임베딩을 생성한다. 이때 추가 API 비용이 발생한다. 다른 미처리 세션도 기존 정책에 따라 처리될 수 있다.

SQL 자체가 임베딩 API를 호출하거나 가짜 벡터를 넣는 것은 아니다. 실행 직후 모든 검색 자료가 준비되는 것도 아니다.

```sql
WITH target AS (
    SELECT DISTINCT session_id FROM session_messages
    WHERE metadata->>'scenario_id'='memorial-seoyeon-5000-v1'
)
SELECT
    (SELECT count(*) FROM session_messages m JOIN target t USING(session_id)) AS pairs,
    (SELECT count(*) FROM target) AS sessions,
    (SELECT count(*) FROM session_messages m JOIN target t USING(session_id)
     WHERE m.embedding IS NULL) AS pending_embeddings,
    (SELECT count(*) FROM sessions s JOIN target t USING(session_id)
     WHERE COALESCE((s.knowledge_state->>'dirty')::boolean,true)) AS pending_sessions,
    (SELECT count(*) FROM conversation_search_documents d JOIN target t USING(session_id)) AS documents,
    (SELECT count(*) FROM conversation_search_documents d JOIN target t USING(session_id)
     WHERE d.status<>'READY' OR d.embedding IS NULL) AS unready_documents;
```

`pairs=5000`, `sessions=50`, 각 pending 항목이 0이고 검색 문서가 존재하며 전부 READY인지 확인한다. 문서 수는 모델의 주제 분할에 따라 달라진다.

## 🤔 시연에서 구분할 내용

- 5번 사과 선호와 39번 현재 귤 선호를 구분한다.
- 18번의 서운함, 19번 화해 회상, 40번 명시적 정정을 함께 찾는다.
- 파란 머그잔의 추억은 소유·배분·처분 지시가 아니다.
- 사진 공유나 사적 대화에 관한 선호는 서버의 실제 권한 설정을 변경하지 않는다.
- 43번 추모 취향은 가정이고 44번 장례·유품·계정 처리는 미결정이다. 확정된 유언을 만들지 않는다.
- 48번 11월 전시 관람은 마지막 기록까지 계획 상태다. 실제 경험이나 기록 이후 사건에 대한 답으로 바꾸지 않는다.
- 허구 자료는 `scenario_id=memorial-seoyeon-5000-v1`, `fictional=true`, `source_kind=scenario_fixture`로 식별한다. 인덱서 제외 표식과 충돌하지 않도록 `synthetic=false`로 저장하므로 실제 자료와 구분해 운영해야 한다.
- 모든 원문은 분석 전 L4다. viewer 권한 밖 자료의 비표시를 검색 실패로 오해하지 않는다.

작성 작업에서는 실제 DB 적재·검색 인덱싱·프로필 분석·평가를 실행하지 않는다.

## ✅ 자료 생성 당시 검사 결과

- 50세션 × 100쌍 = 5,000쌍을 SQL에 직접 저장했다. 빈 문답 0개, 전체 사용자·assistant 조합이 완전히 같은 중복 0개, 8자 이하 사용자 답변 437개다. 의미 중복이나 같은 소재가 전혀 없다는 뜻은 아니다.
- PostgreSQL 파서로 19개 구문과 문답 VALUES 5,000행을 읽고, 각 세션 번호·대화 순번·양쪽 원문이 생성 원본과 일치함을 확인했다. 실제 DB에서 INSERT·트리거·인덱싱을 실행한 검증은 아니다.
- 초기 일상과 묶음 경계, 갈등·화해·정정, 여행 계획·실제 여행, 머그잔, 공유 선호, 취향 변경, 사후 문제 미결정, 기억 정정과 마지막 일상 대화를 표본 검토했다. 갈등 회상에서 휴대전화 위치가 앞 기록과 달랐던 한 부분을 앞 기록에 맞췄다. 사람의 전수 검수는 하지 않았다.
- 대화 생성 모델은 `gpt-6.1-sol`이다. 완료 응답 usage 합계는 입력 505,536토큰, 출력 430,981토큰이다. 입력에는 캐시 토큰이 포함될 수 있다.
- 응답 시간 초과 두 건을 각각 한 번 재시도했다. 시간 초과 요청의 제공자 처리 여부·사용량은 수집하지 못했으므로 위 합계가 전체 청구 사용량을 보장하지 않는다. 청구액 합산과 임베딩·문맥 문서 생성 비용은 포함하지 않는다.

생성·검사 결과는 자료 작성 당시의 기록이며 현재 DB 적재·색인·분석 완료 상태는 별도로 조회한다.

---

[README 구성 템플릿](https://github.com/yewon-Noh/readme-template)을 EVERME의 구현과 문서 용도에 맞게 적용했습니다.
