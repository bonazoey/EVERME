-- Preserve existing legacy voice values while allowing Realtime voices.
ALTER TABLE everme_settings DROP CONSTRAINT IF EXISTS everme_settings_voice_code;
ALTER TABLE everme_settings ALTER COLUMN voice_code SET DEFAULT 'marin';
ALTER TABLE everme_settings ADD CONSTRAINT everme_settings_voice_code CHECK (
    voice_code IN ('male-calm', 'male-warm', 'male-bright', 'male-clear',
        'female-calm', 'female-warm', 'female-bright', 'alloy', 'ash', 'ballad',
        'coral', 'echo', 'sage', 'shimmer', 'verse', 'marin', 'cedar')
);
