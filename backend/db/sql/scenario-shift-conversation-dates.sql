-- PostgreSQL: a/b/c 테스트 시나리오의 미래 대화 시각을 현재~과거로 이동한다.
-- 전체 파일을 한 번에 실행한다. 실행 전/후 계정별 범위와 미래 대화쌍 수를 출력한다.
-- 세 계정의 시나리오 전체에 동일한 시간 차를 적용하여 기록 간 간격을 보존한다.
-- 미래 기록이 없으면 변경하지 않으므로 반복 실행해도 계속 과거로 밀리지 않는다.
-- 대화 본문에 적힌 날짜/사건 연도는 수정하지 않는다.
-- 임베딩과 검색 문서 상태, 색인 체크포인트는 변경하지 않는다. 재색인을 요청하지 않는다.

BEGIN;
SET LOCAL search_path = public;
SET LOCAL TIME ZONE 'Asia/Seoul';

-- 시각 변경 중 대화 저장/색인과 충돌하지 않도록 직렬화한다.
LOCK TABLE sessions, session_messages
    IN SHARE ROW EXCLUSIVE MODE;

CREATE TEMP TABLE scenario_date_messages ON COMMIT DROP AS
SELECT m.id, m.session_id, s.owner_email,
    m.user_received_at, m.assistant_received_at, m.created_at
FROM session_messages m
JOIN sessions s USING (session_id)
WHERE s.conversation_type = 'owner'
    AND (s.owner_email, m.metadata->>'scenario_id') IN (
        ('a@a.com', 'medical-minjun-5000-v1'),
        ('a@a.com', 'medical-minjun-supplement-5000-v1'),
        ('b@b.com', 'legal-jeonghee-5000-v1'),
        ('b@b.com', 'legal-jeonghee-supplement-5000-v1'),
        ('c@c.com', 'memorial-seoyeon-5000-v1'),
        ('c@c.com', 'memorial-seoyeon-supplement-2000-v1')
    );
CREATE UNIQUE INDEX ON scenario_date_messages (id);

SELECT 'before' AS phase, owner_email, count(*) AS pairs,
    min(user_received_at) AS first_at, max(assistant_received_at) AS last_at,
    count(*) FILTER (WHERE greatest(user_received_at, assistant_received_at, created_at)
        > CURRENT_TIMESTAMP) AS future_pairs
FROM scenario_date_messages
GROUP BY owner_email ORDER BY owner_email;

-- 고정 -1년 대신 실제 최댓값에서 계산하므로 더 먼 미래 기록도 처리한다.
-- 세션 생성 시각까지 포함한 최댓값을 실행 시각 기준 24시간 전으로 이동한다.
CREATE TEMP TABLE scenario_date_shift ON COMMIT DROP AS
SELECT CASE WHEN max(greatest(m.user_received_at, m.assistant_received_at,
        m.created_at, s.created_at)) > CURRENT_TIMESTAMP
    THEN max(greatest(m.user_received_at, m.assistant_received_at,
        m.created_at, s.created_at)) - (CURRENT_TIMESTAMP - interval '24 hours')
    ELSE interval '0 seconds' END AS shift_by
FROM scenario_date_messages m JOIN sessions s USING (session_id);

SELECT shift_by AS subtract_from_all_scenario_dates FROM scenario_date_shift;

-- 일반 대화와 섞인 세션은 생성 시각을 함께 옮길 수 없으므로 중단한다.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM session_messages m
        WHERE m.session_id IN (SELECT session_id FROM scenario_date_messages)
            AND NOT EXISTS (SELECT 1 FROM scenario_date_messages t WHERE t.id = m.id)
    ) THEN
        RAISE EXCEPTION '시나리오 외 대화가 섞인 세션이 있습니다. 변경 없이 중단합니다.';
    END IF;
END $$;

UPDATE session_messages m
SET user_received_at = t.user_received_at - d.shift_by,
    assistant_received_at = t.assistant_received_at - d.shift_by,
    created_at = t.created_at - d.shift_by,
    metadata = m.metadata || jsonb_build_object(
        'user_received_at', t.user_received_at - d.shift_by,
        'assistant_received_at', t.assistant_received_at - d.shift_by
    )
FROM scenario_date_messages t CROSS JOIN scenario_date_shift d
WHERE m.id = t.id AND d.shift_by > interval '0 seconds';

UPDATE sessions s
SET created_at = s.created_at - d.shift_by
FROM scenario_date_shift d
WHERE s.session_id IN (SELECT session_id FROM scenario_date_messages)
    AND d.shift_by > interval '0 seconds';

-- context.timestamp는 ChatMemory 정렬용이며 실제 발화 시각이 아니므로 보존한다.
-- 분석/작업/색인 생성 시각도 실제 처리 시각이므로 보존한다.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM session_messages m JOIN scenario_date_messages t USING (id)
        WHERE greatest(m.user_received_at, m.assistant_received_at, m.created_at)
            > CURRENT_TIMESTAMP
    ) THEN
        RAISE EXCEPTION '미래 대화 시각이 남아 있습니다. 전체 변경을 취소합니다.';
    END IF;
END $$;

SELECT 'after' AS phase, t.owner_email, count(*) AS pairs,
    min(m.user_received_at) AS first_at, max(m.assistant_received_at) AS last_at,
    count(*) FILTER (WHERE greatest(m.user_received_at, m.assistant_received_at, m.created_at)
        > CURRENT_TIMESTAMP) AS future_pairs
FROM session_messages m JOIN scenario_date_messages t USING (id)
GROUP BY t.owner_email ORDER BY t.owner_email;

COMMIT;
