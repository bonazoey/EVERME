<div align="center">

<img src="public/everme_logo.svg" width="96" alt="EVERME 로고" />

# EVERME Front-end

**나를 이어가는 대화**

<img alt="Next.js 16.4.6" src="https://img.shields.io/badge/Next.js%2016.4.6-000000?style=flat-square&logo=nextdotjs&logoColor=white" />
<img alt="React 19.3.0" src="https://img.shields.io/badge/React%2019.3.0-149ECA?style=flat-square&logo=react&logoColor=white" />
<img alt="Tailwind CSS 4.3.3" src="https://img.shields.io/badge/Tailwind%20CSS%204.3.3-06B6D4?style=flat-square&logo=tailwindcss&logoColor=white" />
<img alt="JavaScript" src="https://img.shields.io/badge/JavaScript-E9C500?style=flat-square&logo=javascript&logoColor=white" />

[프로젝트 소개](../README.md) · [Back-end](../backend/README.md) · [UI 개발 지침](AGENTS.md)

</div>

## 📝 소개

Next.js App Router 기반 웹 클라이언트입니다. 인증, 사용자 대화·실시간 음성, 클론 대시보드, 정보이용자·그룹 권한, 초대, AI 대변인·근거 패널을 백엔드 API와 연결합니다. 제품 소개는 [루트 README](../README.md)를 참고합니다.

## 🖥️ 화면 구성

| 경로 | 기능 |
| --- | --- |
| `/`, `/signup` | 로그인·회원가입·동의·이메일 확인 |
| `/oauth/google/callback`, `/oauth/google/signup` | Google 로그인 결과·추가 가입 정보 |
| `/reset-password`, `/reset-password/new` | 비밀번호 재설정 |
| `/recover-account`, `/recover-account/confirm` | 계정 복구 |
| `/owner/chat` | 텍스트·음성 대화, 이력·정정·재생성 |
| `/owner/clone` | 평가·통계, 영역별 요소 점수·근거, 분석 실행·진행률 |
| `/owner/members` | 초대·개인/그룹 권한·변경 저장·철회·접근 이력 |
| `/viewer/invitations` | 받은 초대 조회·수락·거절 |
| `/viewer/clones` | 현재 이용 가능한 클론 목록 |
| `/viewer/chat` | 대변인 대화, 음성, 사실·추론·출처·신뢰도 확인 |
| `/settings` | 프로필·개인정보·보안·AI 설정 |

서비스 layout은 인증 초기화·프로필 상태를 확인하고 로그인 화면으로 이동시킵니다. 라우트 그룹 이름 `(auth)`·`(service)` 자체는 권한 제어가 아니며 최종 접근 허용은 서버에서 판단합니다.

## ⚙️ 기술 스택

| 구분 | 구성 |
| --- | --- |
| 웹 프레임워크 | Next.js 16.4.6 · App Router · React 19.3.0 |
| 언어·스타일 | JavaScript · Tailwind CSS 4.3.3 |
| API·상태 | Axios · Fetch/SSE · React Context |
| 음성 | 브라우저 마이크·실시간 연결·검증 음성 재생 |
| 검사·빌드 | ESLint · Node test runner · next build |

## 🛠️ 프로젝트 구조

```text
src/
  app/
    (auth)/         인증 화면
    (service)/      사용자·정보이용자·설정 화면과 사이드바
    apis/           Axios·인증 fetch·도메인별 API·SSE 파서
    context/        인증·모드·대화 목록·분석 진행 상태
    globals.css     테마 토큰·기본 스타일
  components/
    chat/           공유 채팅·음성·근거 패널
  common/           공용 유틸리티
  constants/        상수
  utils/            입력 보조 유틸리티
tests/              스트리밍·음성·재생 관련 Node 테스트
```

- `AuthContext`는 로컬 JWT 복원·회원 정보·로그아웃 상태를 관리합니다. Axios와 `authenticatedFetch`는 토큰 만료 시 갱신·재시도를 처리합니다.
- `ChatSessions`는 서버의 대화 목록과 현재 대화를 관리합니다. 빈 새 대화는 첫 메시지 전까지 저장된 이력으로 취급하지 않습니다.
- `AnalysisRefresh`는 분석 작업 등록·복원·SSE 구독과 완료 후 화면 갱신을 관리합니다. `CloneDashboard`는 대시보드·요소 점수를 조회합니다.
- `ChatContent`와 `src/components/chat/`의 공유 모듈이 사용자·정보이용자 대화를 구성합니다. `ownerVoiceSession.mjs`는 실제 음성 세션과 중단·정리 흐름을 담당합니다.
- 음성 재생은 답변 저장·검증 상태와 연결됩니다. 검증 전 초안과 확정된 답변·후속 신뢰도 이벤트를 혼동하지 않습니다.
- 정보이용자 관리 화면은 서버 API와 연결되어 있습니다. 저장 전 편집 상태와 서버에 반영된 권한을 구분합니다.

## 🎨 디자인과 접근성

밝은 세이지 녹색 테마, 녹색 그라데이션 사이드바와 연한 콘텐츠 바탕을 사용합니다. 색상은 `globals.css`, 글꼴은 루트 `layout.js`의 `next/font` 설정을 기준으로 합니다. 본문은 Inter·Noto Sans KR, 제목은 Libre Caslon Text·Noto Serif KR 조합입니다.

화면 스타일은 JSX의 Tailwind 유틸리티를 사용합니다. 사이드바 폭은 기본 264px·중간 화면 240px·접힘 80px이며 layout과 함께 변경합니다. 모바일·키보드 포커스·Escape·IME 조합·마이크 권한 거절·재생 중단을 함께 확인합니다. 세부 지침은 [AGENTS.md](AGENTS.md)를 따릅니다.

## 🤔 기술적 과제와 처리 방식

| 과제 | 현재 처리 |
| --- | --- |
| 여러 요청의 토큰 만료 처리 | Axios와 authenticatedFetch에서 갱신·재시도, 동시 갱신 요청 공유 |
| 분석 상태를 화면 이동 후 복원 | AnalysisRefresh에서 최근 작업과 SSE 상태 연결 |
| 새 발화·재생 중단 시 이전 음성의 늦은 도착 | 음성 세션 취소·중단과 검증된 답변 재생 계약 유지 |
| 저장 전 권한 편집과 실제 권한 구분 | 로컬 편집·저장 결과·서버 충돌을 구분해 표시 |
| 데스크톱·접힌 사이드바·모바일 배치 | layout의 --sidebar-width와 grid를 함께 조정 |

## 🚀 실행 방법

Node.js·npm과 8080 포트의 백엔드를 준비한 뒤 frontend 폴더에서 실행합니다.

```powershell
npm ci
npm run dev
```

기본 주소는 http://localhost:3000 입니다. Axios 기본 주소 `/backend`를 `next.config.mjs`가 `http://localhost:8080`으로 전달합니다. 프록시 대상은 현재 고정 설정이므로 배포 환경에 맞게 변경합니다. 개발 중 다른 기기에서 접근할 수 있도록 로컬 IPv4를 `allowedDevOrigins`에 추가합니다.

## ✅ 검증·배포 빌드

```powershell
npm run lint
node --test tests/ownerVoiceSession.test.mjs tests/ownerReplyStream.test.mjs tests/segmentedAudioPlayback.test.mjs tests/pcmStreamPlayback.test.mjs
npm run build
npm run start
```

`start`는 생성된 빌드를 실행합니다. `next/font/google`을 사용하는 초기 빌드는 폰트 다운로드 네트워크가 필요할 수 있습니다. 자동 검사와 실제 브라우저·마이크·외부 AI·권한 정책 검증은 구분합니다. HTTPS 또는 localhost 등 마이크를 사용할 수 있는 환경과 지원 브라우저를 준비합니다.

## 💁 프로젝트 팀원

| 팀원 | 담당 기능 |
| :---: | --- |
| 김예훈 | 초대·개인/그룹 권한, AI 대변인, RAG·Tool Calling, 사실·추론·근거·불확실성, 접근 통제 |
| 도호영 | 대화 분석·정보 분류, 민감도 정책, RDB·벡터 저장, 정보 갱신·충돌 관리, 클론 생성 |
| 이민형 | 회원·인증·사용자 관리, 텍스트·음성 대화, 대화 기록·개인화 문맥 |

---

[README 구성 템플릿](https://github.com/yewon-Noh/readme-template)을 EVERME의 구현과 문서 용도에 맞게 적용했습니다.
