-- 날짜 변경 SQL 대상인 a/b/c 시나리오의 자동 색인 예약만 취소한다.
-- 반드시 같은 DB를 쓰는 모든 백엔드를 중지하거나 index.enabled=false로 재시작한 뒤 실행한다.
-- 이미 실행 중인 작업/API 호출을 이 SQL로 중단할 수는 없다.
-- 기존 임베딩/검색 문서는 보존하며 STALE을 READY로 바꾸지 않는다.
-- 원래 체크포인트 백업이 없으므로 이전 상태 복원이 아닌 대기열 제외 처리다.
BEGIN;
SET LOCAL search_path = public;
LOCK TABLE sessions IN SHARE ROW EXCLUSIVE MODE;

CREATE TEMP TABLE cancel_scenario_index_targets ON COMMIT DROP AS
SELECT DISTINCT s.session_id
FROM sessions s JOIN session_messages m USING (session_id)
WHERE s.conversation_type = 'owner'
    AND (s.owner_email, m.metadata->>'scenario_id') IN (
        ('a@a.com', 'medical-minjun-5000-v1'),
        ('a@a.com', 'medical-minjun-supplement-5000-v1'),
        ('b@b.com', 'legal-jeonghee-5000-v1'),
        ('b@b.com', 'legal-jeonghee-supplement-5000-v1'),
        ('c@c.com', 'memorial-seoyeon-5000-v1'),
        ('c@c.com', 'memorial-seoyeon-supplement-2000-v1')
    );

-- 취소 직전 상태를 별도 감사 테이블 없이 세션 JSON에 보관한다.
-- version=1은 현재 스케줄러의 버전 불일치 조건에서도 제외하기 위한 값이며,
-- 미완료 색인이 완료되었다는 의미가 아니다. through/historyPosition은 보존한다.
UPDATE sessions s
SET knowledge_state = (s.knowledge_state - 'retryAt' - 'lease' - 'leaseUntil')
    || jsonb_build_object(
        'scenarioIndexCancellation', jsonb_build_object(
            'cancelledAt', CURRENT_TIMESTAMP,
            'previousState', s.knowledge_state - 'scenarioIndexCancellation'
        ),
        'dirty', false, 'rebuild', false, 'version', 1,
        'revision', COALESCE((s.knowledge_state->>'revision')::bigint, 0) + 1
    )
FROM cancel_scenario_index_targets t
WHERE s.session_id = t.session_id;

-- pending_sessions는 0이어야 한다. 검색 문서 상태는 복원하지 않는다.
SELECT s.owner_email, count(*) AS cancelled_sessions,
    count(*) FILTER (WHERE COALESCE((s.knowledge_state->>'dirty')::boolean, false)
        OR COALESCE((s.knowledge_state->>'version')::int, 0) <> 1) AS pending_sessions
FROM sessions s JOIN cancel_scenario_index_targets t USING (session_id)
GROUP BY s.owner_email ORDER BY s.owner_email;

SELECT s.owner_email, d.status, count(*) AS documents
FROM conversation_search_documents d JOIN sessions s USING (session_id)
JOIN cancel_scenario_index_targets t USING (session_id)
GROUP BY s.owner_email, d.status ORDER BY s.owner_email, d.status;
COMMIT;
