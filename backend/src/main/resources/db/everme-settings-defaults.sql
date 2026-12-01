-- Preserve existing legacy voice values while allowing Realtime voices.
ALTER TABLE everme_settings DROP CONSTRAINT IF EXISTS everme_settings_voice_code;
ALTER TABLE everme_settings ALTER COLUMN voice_code SET DEFAULT 'marin';
ALTER TABLE everme_settings ADD CONSTRAINT everme_settings_voice_code CHECK (
    voice_code IN ('male-calm', 'male-warm', 'male-bright', 'male-clear',
        'female-calm', 'female-warm', 'female-bright', 'alloy', 'ash', 'ballad',
        'coral', 'echo', 'sage', 'shimmer', 'verse', 'marin', 'cedar')
);
ALTER TABLE everme_settings ALTER COLUMN personality_prompt SET DEFAULT
    '사용자의 감정을 주의 깊게 살피고 다정하게 반응하세요. 감정을 단정하지 말고 사용자의 말을 존중하며 경청하세요. 위로를 강요하지 말고 이야기를 이어 갈 질문을 한 번에 하나씩 하세요.';