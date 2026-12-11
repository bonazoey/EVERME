-- a@a.com / b@b.com / c@c.com의 전체 대화에 연결된 STALE 검색 문서를 복원한다.
-- 특정 시나리오 ID나 최근 100쌍으로 제한하지 않는다. 27,000쌍의 원문을 다시 색인하지 않는다.
-- 실행 전 같은 DB를 사용하는 백엔드를 중지해 색인 작업과 경합하지 않게 한다.
-- 원문 지문이 하나라도 다르거나 임베딩/출처가 없으면 전체 복원을 중단한다.
-- 원문·날짜·임베딩·문서 내용·knowledge_state는 변경하지 않으며 외부 API를 호출하지 않는다.
BEGIN;
SET LOCAL search_path = public;
SET LOCAL lock_timeout = '5s';
LOCK TABLE sessions IN SHARE MODE;
LOCK TABLE session_messages IN SHARE MODE;
LOCK TABLE conversation_search_documents IN SHARE ROW EXCLUSIVE MODE;

CREATE TEMP TABLE restore_search_targets ON COMMIT DROP AS
SELECT d.id, s.owner_email
FROM conversation_search_documents d
JOIN sessions s USING (session_id)
WHERE s.owner_email IN ('a@a.com', 'b@b.com', 'c@c.com')
    AND d.status = 'STALE';

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM conversation_search_documents d
        JOIN restore_search_targets t USING (id)
        WHERE d.embedding IS NULL
            OR jsonb_typeof(d.sources) IS DISTINCT FROM 'array'
            OR d.sources IS NULL OR d.sources = '[]'::jsonb
    ) THEN
        RAISE EXCEPTION '복원 중단: 임베딩 또는 출처 목록이 없는 문서가 있습니다.';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM conversation_search_documents d
        JOIN restore_search_targets t USING (id)
        CROSS JOIN LATERAL jsonb_array_elements(d.sources) e
        LEFT JOIN session_messages m ON m.id = (e->>'message_id')::bigint
        WHERE m.id IS NULL OR m.session_id <> d.session_id
            OR m.metadata->>'deleted_at' IS NOT NULL
            OR COALESCE((m.metadata->>'synthetic')::boolean, false)
            OR e->>'fingerprint' IS DISTINCT FROM md5(concat_ws('|',
                m.id::text, m.user_text, m.assistant_text, m.access_level::text,
                COALESCE(m.metadata->>'deleted_at', ''),
                COALESCE(m.metadata->>'synthetic', 'false')))
    ) THEN
        RAISE EXCEPTION '복원 중단: 원문 지문 불일치 또는 삭제·출처 변경 문서가 있습니다. 날짜 변경만으로는 지문이 달라지지 않습니다.';
    END IF;
END $$;

UPDATE conversation_search_documents d
SET status = 'READY', updated_at = CURRENT_TIMESTAMP
FROM restore_search_targets t
WHERE d.id = t.id;

SELECT owner_email, count(*) AS restored_documents
FROM restore_search_targets
GROUP BY owner_email ORDER BY owner_email;

SELECT s.owner_email, d.status, count(*) AS documents
FROM conversation_search_documents d JOIN sessions s USING (session_id)
WHERE s.owner_email IN ('a@a.com', 'b@b.com', 'c@c.com')
GROUP BY s.owner_email, d.status ORDER BY s.owner_email, d.status;
COMMIT;
