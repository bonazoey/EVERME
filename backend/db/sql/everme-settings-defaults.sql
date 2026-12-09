-- 이전 화면용 목소리 코드(male-*, female-*)를 기본 Realtime 목소리 marin으로 바꾸고,
-- 이후에는 Realtime 목소리 코드만 저장되도록 CHECK 제약을 좁힌다. 여러 번 실행해도 결과가 같다.
-- 허용 목록은 OwnerAudioService.VOICE_NAMES, MemberController.updateSettings의 @Pattern과 같아야 한다.
BEGIN;

UPDATE everme_settings
SET voice_code = 'marin', updated_at = CURRENT_TIMESTAMP
WHERE voice_code NOT IN ('alloy', 'ash', 'ballad', 'coral', 'echo', 'sage', 'shimmer', 'verse', 'marin', 'cedar');

ALTER TABLE everme_settings DROP CONSTRAINT IF EXISTS everme_settings_voice_code;
ALTER TABLE everme_settings ALTER COLUMN voice_code SET DEFAULT 'marin';
ALTER TABLE everme_settings ADD CONSTRAINT everme_settings_voice_code CHECK (
    voice_code IN ('alloy', 'ash', 'ballad', 'coral', 'echo', 'sage', 'shimmer', 'verse', 'marin', 'cedar')
);

COMMIT;
