-- Remove only the retired account-level AI response style. Voice and analyzed persona are retained.
BEGIN;
SET LOCAL lock_timeout = '5s';
ALTER TABLE public.everme_settings DROP COLUMN IF EXISTS personality_prompt;
ALTER TABLE public.everme_settings DROP COLUMN IF EXISTS personality_code;
COMMIT;
