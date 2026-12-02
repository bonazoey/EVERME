ALTER TABLE public.member ADD COLUMN IF NOT EXISTS two_factor_enabled boolean NOT NULL DEFAULT false;

CREATE TABLE IF NOT EXISTS public.auth_sessions (
  id uuid PRIMARY KEY,
  member_email varchar(254) NOT NULL REFERENCES public.member(email) ON DELETE CASCADE,
  device_id uuid,
  user_agent varchar(500) NOT NULL DEFAULT '',
  ip_address varchar(45) NOT NULL DEFAULT '',
  created_at timestamptz NOT NULL DEFAULT now(),
  expires_at timestamptz NOT NULL,
  revoked_at timestamptz
);

CREATE INDEX IF NOT EXISTS auth_sessions_member_active_idx
  ON public.auth_sessions(member_email, expires_at) WHERE revoked_at IS NULL;

ALTER TABLE public.auth_sessions ADD COLUMN IF NOT EXISTS device_id uuid;
CREATE UNIQUE INDEX IF NOT EXISTS auth_sessions_member_device_active_idx
  ON public.auth_sessions(member_email, device_id)
  WHERE revoked_at IS NULL AND device_id IS NOT NULL;
