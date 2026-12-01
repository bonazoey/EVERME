-- 기존 미등급 원문은 사용자 요청에 따라 L1으로 처리한다. 자동 민감도 판정 결과가 아니다.
BEGIN;
ALTER TABLE public.session_messages ADD COLUMN IF NOT EXISTS access_level integer;
UPDATE public.session_messages
SET access_level = CASE
  WHEN metadata->'classification'->>'level' IN ('L1','L2','L3','L4')
    THEN right(metadata->'classification'->>'level', 1)::integer
  ELSE 1 END
WHERE access_level IS NULL;
UPDATE public.session_messages
SET metadata = jsonb_set(COALESCE(metadata, '{}'::jsonb), '{access_level}', to_jsonb(access_level), true)
WHERE metadata->>'access_level' IS DISTINCT FROM access_level::text;
UPDATE public.session_messages
SET metadata = jsonb_set(metadata, '{classification}',
  jsonb_build_object('level', 'L' || access_level::text, 'reason', '기존 미등급 자료 기본값',
    'policyVersion', 'legacy-backfill-v1', 'source', 'legacy_backfill'), true)
WHERE metadata->'classification'->>'level' IS NULL;
ALTER TABLE public.session_messages ALTER COLUMN access_level SET DEFAULT 4;
ALTER TABLE public.session_messages ALTER COLUMN access_level SET NOT NULL;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='public.session_messages'::regclass AND conname='message_access_level_range') THEN
    ALTER TABLE public.session_messages ADD CONSTRAINT message_access_level_range CHECK (access_level BETWEEN 1 AND 4);
  END IF;
END $$;
CREATE INDEX IF NOT EXISTS session_messages_access_level_idx ON public.session_messages(access_level);
COMMENT ON COLUMN public.session_messages.access_level IS '사용자 원문 공개 등급 1~4. 기존 미등급은 L1 이관, 신규 미판정은 L4';
COMMIT;
