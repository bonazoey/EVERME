-- Run manually. Replace the email below with the target owner email.
-- Keeps the latest 100 active owner pairs; archives older saved, embedded records.
-- Reuses existing embeddings. No external API calls. Safe to repeat.
BEGIN;
SET LOCAL search_path = public;
CREATE TEMP TABLE archive_owner (owner_email text NOT NULL) ON COMMIT DROP;
INSERT INTO archive_owner VALUES ('a@a.com');

WITH overflow AS MATERIALIZED (
      SELECT m.id FROM session_messages m JOIN sessions s ON s.session_id=m.session_id
      WHERE s.owner_email=(SELECT owner_email FROM archive_owner) AND s.conversation_type='owner'
        AND s.is_active=true AND m.metadata->>'deleted_at' IS NULL
      ORDER BY m.sequence_no DESC OFFSET 100
    ), eligible AS MATERIALIZED (
      SELECT m.* FROM session_messages m JOIN overflow o ON o.id=m.id
      WHERE m.status='saved' AND m.embedding IS NOT NULL
        AND COALESCE((m.metadata->>'synthetic')::boolean,false)=false
    ), inserted AS (
      INSERT INTO vector_store(owner_email,source_session_record_id,content,embedding,metadata)
      SELECT (SELECT owner_email FROM archive_owner),m.id,m.content,m.embedding,m.metadata
        || jsonb_build_object('record_type','conversation_archive',
             'source_ids',jsonb_build_array(m.id::text),
             'source_excerpts',jsonb_build_array(jsonb_build_object('source_id',m.id::text,'user_text',m.user_text)))
      FROM eligible m
      ON CONFLICT(source_session_record_id) DO NOTHING
      RETURNING source_session_record_id
    )
    UPDATE session_messages m SET status='archived'
    FROM eligible e WHERE m.id=e.id AND m.status='saved'
      AND (EXISTS(SELECT 1 FROM inserted i WHERE i.source_session_record_id=m.id)
        OR EXISTS(SELECT 1 FROM vector_store v WHERE v.source_session_record_id=m.id AND v.owner_email=(SELECT owner_email FROM archive_owner)))
RETURNING m.id AS archived_message_id;

COMMIT;
