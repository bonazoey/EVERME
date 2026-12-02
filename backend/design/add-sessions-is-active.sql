-- 기존 대화방의 삭제 상태를 보존하면서 활성 여부 기준으로 전환한다.
BEGIN;
ALTER TABLE public.sessions ADD COLUMN IF NOT EXISTS is_active boolean NOT NULL DEFAULT true;
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.columns
    WHERE table_schema='public' AND table_name='sessions' AND column_name='deleted_at') THEN
    EXECUTE 'UPDATE public.sessions SET is_active=false WHERE deleted_at IS NOT NULL';
  END IF;
END $$;
ALTER TABLE public.sessions DROP COLUMN IF EXISTS deleted_at;
UPDATE public.context c SET is_active=false
FROM public.sessions s WHERE c.conversation_id=s.memory_key AND s.is_active=false AND c.is_active=true;
COMMIT;
