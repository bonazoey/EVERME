<div align="center">

<img src="../../frontend/public/everme_logo.svg" width="96" alt="EVERME 로고" />

# EVERME Scenario 02 · 생활·재산·돌봄

**나를 이어가는 대화**

<img alt="PostgreSQL" src="https://img.shields.io/badge/PostgreSQL-4169E1?style=flat-square&logo=postgresql&logoColor=white" />
<img alt="허구 시연 데이터" src="https://img.shields.io/badge/%ED%97%88%EA%B5%AC%20%EC%8B%9C%EC%97%B0%20%EB%8D%B0%EC%9D%B4%ED%84%B0-4C7059?style=flat-square" />

[통합 시연](DEMO_SCENARIOS.md) · [프로젝트 소개](../../README.md)

</div>

## 📝 소개와 자료 범위

이 문서의 적재 수치와 조회는 기본 SQL 5,000쌍만 대상으로 한다. 추가 자료는 [추가 SQL](sql/scenario-02-legal-supplement-5000.sql)의 50세션·5,000쌍이며 시나리오 ID는 legal-jeonghee-supplement-5000-v1이다. 전체 설계량은 100세션·10,000쌍이며 실제 적재 완료를 뜻하지 않는다. 추가 기록 날짜는 2026-10-26~2027-02-01인 허구 시나리오 시간이다.

발표용 질문은 [통합 시연](DEMO_SCENARIOS.md)을 참고한다. 은행 동행을 포괄 재산 위임으로, 시설 고려를 입주 동의로 확대하지 않는다.

`sql/scenario-02-legal-5000.sql`은 기존 테스트 회원 `b@b.com`에 50개 세션과 5,000쌍의 대화를 추가한다. 첫 번째 시나리오 자료는 변경하지 않는다. 계정과 기존 지식 검색 스키마가 먼저 있어야 한다.

## 🚀 실행 방법

1. 기존 DB 접속 도구에서 대상 DB와 회원을 확인한다. 인덱싱 비용을 나중에 발생시키려면 SQL 실행 전에 백엔드의 `knowledge.index.enabled=false`로 자동 인덱싱을 중지한다.
2. `scenario-02-legal-5000.sql` 전체를 한 번 실행한다. DBeaver에서는 개별 문장 실행 대신 전체 스크립트 실행을 사용한다. 오류 발생 시 해당 연결에서 `ROLLBACK;` 후 원인을 확인한다.
3. 마지막 조회에서 `pairs=5000`, `sessions=50`, `pending_analysis=5000`을 확인한다. 동일 시나리오 재실행은 오류로 중단하며 자동 삭제·덮어쓰기는 하지 않는다.
4. 인덱싱하려면 기존 백엔드를 `knowledge.index.enabled=true`로 실행한다. 이 단계에서 기존 서비스가 원문 임베딩과 문맥 검색 문서를 만들며 실제 API 비용이 발생한다. SQL 자체는 외부 API를 호출하지 않는다.
5. 아래 조회를 반복해 `pending_embeddings=0`, `pending_sessions=0`, `unready_documents=0` 및 검색 문서가 존재하는지 확인한다. 실패하면 서버 로그와 세션의 `knowledge_state`를 확인한다. 문서 수는 모델의 주제 분할 결과에 따라 달라진다.

```sql
WITH target AS (
    SELECT DISTINCT session_id FROM session_messages
    WHERE metadata->>'scenario_id'='legal-jeonghee-5000-v1'
)
SELECT
    (SELECT count(*) FROM session_messages m JOIN target t USING(session_id)
     WHERE m.embedding IS NULL) AS pending_embeddings,
    (SELECT count(*) FROM sessions s JOIN target t USING(session_id)
     WHERE COALESCE((s.knowledge_state->>'dirty')::boolean,true)) AS pending_sessions,
    (SELECT count(*) FROM conversation_search_documents d JOIN target t USING(session_id)) AS documents,
    (SELECT count(*) FROM conversation_search_documents d JOIN target t USING(session_id)
     WHERE d.status<>'READY' OR d.embedding IS NULL) AS unready_documents;
```

백그라운드 처리는 기존 대상 선택 정책을 따르므로 다른 미처리 세션도 처리할 수 있다. 전체 backfill을 추가 실행할 필요는 없다. 분석·평가는 별도 작업이며 이 SQL에서는 실행하지 않는다.

이전 반복 템플릿 SQL을 이미 실행했다면 같은 시나리오 ID 때문에 적재가 중단된다. 이 파일은 기존 자료를 자동으로 교체하거나 삭제하지 않으므로, 해당 시나리오의 적재 여부와 연결된 검색 자료를 먼저 확인해야 한다.

## 🎬 데이터 구성

- 이전의 10문답 반복 템플릿을 제거하고 세션별 실제 문답 100쌍씩을 SQL에 담았다. 각 세션은 25쌍씩 생성하면서 직전 15쌍과 누적 사건 메모를 이어받는 방식이다. 생성 과정에는 실제 LLM 비용이 발생했지만 완성된 SQL 재실행에는 대화 생성 API가 필요하지 않다.
- 일상 사건, 감정, 소주제 전환, 짧은 답, 조건, 미확인과 정정이 이어지도록 구성했다. 기계적인 전체 문답 중복·빈 문답·개수 검사와 주요 세션 표본 검토는 사람의 5,000쌍 전수 검수를 대신하지 않는다.
- 2026년 1월 2일부터 6일 간격으로 50세션, 각 100쌍을 구성한다. 인물은 허구이며 진단·법적 능력·문서 효력의 정답 라벨은 붙이지 않는다.
- `fictional=true`, `source_kind=scenario_fixture`, 시나리오 ID로 구분한다. 기존 인덱서가 제외하는 `synthetic=true`는 사용하지 않는다. 테스트 자료를 실제 데이터와 구분해 관리해야 한다.
- 전부 L4·분석 대기다. viewer의 권한 부족으로 인한 비표시와 검색 실패를 구분한다.
- 의미 벡터 대신 영벡터나 난수를 넣거나 미처리 문서를 READY로 표시하지 않는다.

이 파일은 수동 실행용이다. 작성 시점에는 실제 DB 적용이나 유료 인덱싱을 실행하지 않았다.

## ✅ 자료 생성 당시 검사 결과

- 반복 패턴을 펼치는 `generate_series` 대신 5,000개의 실제 사용자·assistant 문답을 SQL의 VALUES에 저장했다.
- 50세션, 세션별 100쌍, 빈 문답 0개, 전체 문답이 완전히 동일한 중복 0개를 확인했다. 8자 이하 사용자 답변은 412개다. 중복 검사는 의미 중복이나 반복 소재가 전혀 없다는 뜻은 아니다.
- 초기 일상, 묶음 연결 경계, 은행 방문 부탁의 범위, 시설 거부·방문·정정·미결정, 후반 일상 대화를 표본으로 읽었다. 사람의 전수 검수·시연 정답률 검증은 미실시다.
- PostgreSQL 파서로 19개 구문을 읽고 VALUES 5,000행을 생성 원본과 대조했다. DB에서 INSERT·트리거·인덱싱을 실행한 검증은 아니다.
- 대화 생성 모델은 `gpt-6.1-sol`이며, 완료 응답 usage 합계는 입력 416,181토큰, 출력 438,557토큰이다. 입력 수에는 캐시 토큰이 포함될 수 있으며 이 수치가 청구 금액은 아니다. 이후 임베딩·문맥 문서 생성 비용은 포함하지 않는다.

생성·검사 결과는 자료 작성 당시의 기록이며 현재 DB 적재·색인·분석 완료 상태는 별도로 조회한다.

---

[README 구성 템플릿](https://github.com/yewon-Noh/readme-template)을 EVERME의 구현과 문서 용도에 맞게 적용했습니다.
