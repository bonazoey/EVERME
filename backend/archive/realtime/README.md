> AI가 읽을 필요가 없습니다. 이 폴더는 빌드에 포함되지 않는 보관용 코드입니다. 작업할 때 참고하거나 수정하지 마세요.

# Realtime 답변 음성(TTS) 보관 코드

답변 음성을 `gpt-realtime-2.1-mini`로 만들던 이전 구현입니다. 2026-12에 `gpt-4o-mini-tts`(Speech API)로 바꾸면서 여기로 옮겼습니다.
음성 입력(마이크 WebRTC, 전사)은 계속 Realtime을 쓰며 이 폴더와 관계없습니다.

## 사용 중지 이유

- Realtime 모델은 대화 모델이라 "원문 그대로 읽기"를 프롬프트로만 지시할 수 있습니다. 질문으로 끝나는 답변에 대답하거나 문장을 바꿔 말하는 경우가 있어,
  전사(transcript)를 원문과 비교하고 다르면 재생성·차단하는 장치가 필요했습니다.
- 비교하려면 구간 음성을 끝까지 만들고 전사를 받은 뒤에야 재생할 수 있어 첫 소리까지 오래 걸렸고, 불일치면 한 번 더 만들어 대기가 두 배가 됐습니다.
- `gpt-4o-mini-tts`는 입력 텍스트를 읽기만 하는 전용 모델이라 위 검증 없이 원문을 읽습니다.

## 다시 쓰게 되는 경우

`gpt-4o-mini-tts`는 2027-01-06 종료 예정이며 공식 대체 모델이 `gpt-realtime-2.1-mini`입니다. 종료 이후에는 아래처럼 복구합니다.

| 파일 | 원래 위치 |
|---|---|
| `AudioListener.java`, `AudioConnectionKey.java`, `TranscriptMismatchException.java` | `src/main/java/com/example/everme/conversation/support/` |
| `SpeechJob.java` (소켓·재시도 하위 작업이 있는 원래 버전) | `src/main/java/com/example/everme/conversation/support/` |
| `OwnerAudioConnectionTest.java` | `src/test/java/com/example/everme/conversation/service/` |
| `VoiceServiceRealtimeTts.java.txt` | `VoiceService`의 `generateSpeech`·`synthesizeSpeech`·`wav`를 이 파일의 필드·메서드로 교체, 끝의 `VOICE_OUTPUT_PROMPT`는 `OwnerPrompts`로 |

전사 비교를 완화한 버전(`matchesAnswer`)은 커밋 `04f946a`, Realtime 구현 전체는 커밋 `3886f12` 직전 기록에서도 볼 수 있습니다.
