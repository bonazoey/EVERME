# 사용자 실시간 음성 대화

마이크 버튼을 한 번 누르면 WebRTC 음성 입력 연결을 유지한다. 사용자 발화가 끝나면 자동 전사하고, 입력창에 넣지 않고 기존 메시지 스트림 API를 호출한다. 저장된 답변의 ID로 음성 API를 호출하고, 출력 전사가 원문과 일치하는지 검증된 WAV만 재생한다. 사용자는 완료·전송 버튼 없이 대화를 이어갈 수 있다.

## 처리 흐름

1. Next.js가 마이크 권한을 요청하고 SDP offer를 생성한다.
2. Spring Boot가 JWT를 확인한 후 서버 API 키로 `/v1/realtime/calls`를 호출한다. 모델과 목소리는 기존 `ai.realtime-model`, `ai.transcription-model`, 사용자 음성 설정을 사용한다. API 키는 브라우저에 전달하지 않는다.
3. Realtime 세션은 `server_vad`로 700ms 침묵 뒤 발화를 구분한다. `create_response=false`로 모델의 독립 답변을 끈다.
4. 전사 완료 이벤트가 오면 기존 `streamOwnerMessage`를 호출한다. 대화 ID·맥락·저장·후속 분석은 기존 서비스를 재사용한다.
5. 브라우저는 저장된 대화 ID·메시지 ID로 기존 음성 API를 호출한다. 서버는 소유권 확인 후 DB의 답변을 `response.create`의 별도 입력으로 보낸다. 모델이 반환한 최종 음성 전사와 저장된 답변을 비교하여 공백 외에 차이가 있으면 PCM을 반환하지 않고 502로 차단한다. 숫자·문장부호를 제거해서 비교하지 않는다. WebRTC의 원격 음성은 재생기에 연결하지 않아 검증 전 음성이 유출되지 않는다.
6. 사용자가 다시 말하면 기존 답변·음성 요청을 중단하고 재생을 멈춘다. 발화 순번으로 이전 전사·답변·오디오의 지연 도착을 무시한다.
7. 종료·Escape·페이지 이동 시 마이크 트랙, WebRTC, 재생, 답변 요청을 정리한다. 서버는 통화 소유자를 확인하고 provider hangup을 요청한다. 서버 연결 정보는 최대 15분 뒤 회수한다.

## 범위와 제약

- 사용자 본인 대화만 지원한다. 정보 이용자 대변인 대화의 음성 버튼은 비활성화한다.
- 기존 대화 서비스가 답변을 완료한 다음 음성을 만들고 최종 전사를 검증하므로 재생까지 지연이 존재한다. 마이크 연결은 계속 유지되며 녹음 파일 업로드·수동 전송은 필요 없다.
- 비교하는 전사는 음성 모델이 보고한 출력 전사다. 실제 파형을 독립적으로 다시 인식한 검증은 아니므로 발음 오류까지 보장하지 않는다. 전사 누락·문장부호 변경도 안전하게 차단한다.
- 텍스트로 입력 중이던 문장은 음성 모드 종료 시 보존한다. 음성 전사와 답변은 대화 기록에 표시하고 기존 저장 경로를 사용한다. 전송 전 발언 수정 단계는 없다.
- HTTPS 또는 localhost와 브라우저 마이크·소리 재생 권한이 필요하다. 실제 모델·네트워크·장치 동작은 실기기에서 별도 확인해야 한다.
- 일반 대화 생성이 아직 완료되지 않은 상태에서 발화를 중단하면 해당 발언은 기존 취소 정책에 따라 저장되지 않을 수 있다.

## 검증

```powershell
cd frontend
node --test tests/ownerVoiceSession.test.mjs
npm run lint
npm run build
cd ../backend
.\gradlew.bat test --tests com.example.everme.controller.OwnerRealtimeApiTests --tests com.example.everme.service.OwnerRealtimeServiceTests --tests com.example.everme.controller.OwnerConversationApiTests --tests com.example.everme.conversation.service.OwnerAudioServiceTests
```

모의 WebRTC 테스트는 자동 전송·재생, 중복 전사, 끼어들기, 권한 대기 중 취소, SDP 연결 중 취소, 음소거, 종료 후 지연 답변을 확인한다. 백엔드 테스트는 로컬 가짜 HTTP 서버로 SDP 중계 정책·API 키 비노출·통화 소유권과 JWT 인증을 검증한다. 실제 OpenAI API 호출은 수행하지 않는다.

Chrome의 격리된 headless 세션에서도 1440×1000, 390×844 화면을 확인했다. 백엔드와 WebRTC를 모의 연결로 대체하여 자동 메시지 전송·저장된 답변 낭독 요청, 음소거, Escape 종료, 기존 입력 보존, 통화 종료 요청, 가로 넘침 없음과 브라우저 예외 없음을 확인했다. 실제 음성 장치·OpenAI 연결 품질을 검증한 결과는 아니다.

공식 문서: [WebRTC](https://developers.openai.com/api/docs/guides/voice-webrtc?voice-api=realtime), [발화 감지](https://developers.openai.com/api/docs/guides/realtime-vad), [클라이언트 이벤트](https://developers.openai.com/api/reference/resources/realtime/client-events).
