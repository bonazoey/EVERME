-- 기존 세션은 실제 브라우저를 판별할 수 없으므로 device_id를 추정해 채우지 않는다.
BEGIN;
ALTER TABLE public.auth_sessions ADD COLUMN IF NOT EXISTS device_id uuid;

CREATE UNIQUE INDEX IF NOT EXISTS auth_sessions_member_device_active_idx
  ON public.auth_sessions(member_email, device_id)
  WHERE revoked_at IS NULL AND device_id IS NOT NULL;
COMMIT;
