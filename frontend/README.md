# EVERME 프론트엔드

Next.js App Router 기반 웹 클라이언트입니다. 인증·사용자 대화·음성·클론 대시보드·초대·대변인 API를 연결하고 있으며 일부 화면에는 예시 데이터가 남아 있습니다.

## 실행

Node.js와 npm을 준비하고 잠금 파일 기준으로 설치합니다.

```powershell
npm ci
npm run dev
```

기본 주소는 http://localhost:3000 입니다. 백엔드는 별도로 8080에서 실행합니다. Axios 기본 주소는 `/backend`이며 `next.config.mjs`가 `/backend/:path*`를 `http://localhost:8080/:path*`로 전달합니다. 배포 시 백엔드 대상 주소를 환경에 맞게 조정합니다.

## 화면과 연결 상태

| 경로 | 내용 |
| --- | --- |
| /, /signup | 로그인·회원가입·동의 |
| /oauth/google/callback, /oauth/google/signup | Google OAuth 결과·추가 가입 정보 |
| /reset-password, /reset-password/new | 비밀번호 재설정 |
| /recover-account, /recover-account/confirm | 계정 복구 |
| /owner/chat | 텍스트·음성 대화와 기록 관리 |
| /owner/clone | 분석·평가 대시보드. 접근 이력 API는 미구현 |
| /owner/members | 초대 발송 연결. 사람·그룹 목록, 등급 변경·삭제는 예시 데이터·로컬 상태 |
| /viewer/invitations | 받은 초대 조회·수락·거절 |
| /viewer/clones | 이용 가능한 클론 조회 |
| /viewer/chat | 현재 대변인 대화·질문·근거 확인 |
| /settings | 프로필·개인정보·보안·AI 설정 |

권한 관리 화면의 슬라이더·그룹 변경은 서버 권한을 변경하지 않습니다. 대변인 백엔드에도 미구현 API가 남아 있습니다.

## 구조

```text
src/
  app/
    (auth)/        # 인증 화면·레이아웃
    (service)/     # 사용자·정보이용자·설정 화면과 사이드바
    apis/          # Axios와 기능별 API 호출
    context/       # AuthContext, ChatSessions, ServiceMode
    globals.css    # Tailwind·테마 토큰·기본 스타일
  components/      # Button, Modal, Field 등 공용 UI
  common/          # 공용 유틸리티
  constants/       # 국가 등 상수
  utils/           # 입력 보조 유틸리티
tests/             # 음성 세션 테스트
```

공유 채팅 화면·입력창·음성 모듈은 `src/components/chat/`에 있으며 음성 세션 구현은 `ownerVoiceSession.mjs`입니다. viewer 대화는 최신 dev의 백그라운드 응답·초안 스트리밍·음성·답변 및 근거 패널 구현을 공통 `ChatContent.js`에서 사용합니다. viewer 페이지는 공통 컴포넌트를 호출하며 이전 viewer 전용 컴포넌트 주입은 제거했습니다. `AuthContext`는 JWT를 브라우저 `localStorage`에서 복원하고 Axios Authorization 헤더에 설정합니다. 실제 접근 허용 여부는 서버가 판단합니다. `(auth)`·`(service)` 라우트 그룹 자체는 접근 제어가 아닙니다.

## 스타일과 상태 관리

- 스타일은 JSX의 Tailwind 유틸리티, 공통 색상은 `globals.css` 토큰을 사용합니다.
- 모달·탭·알림은 화면 로컬 상태로 관리하고 페이지 이동·대화 식별에 URL을 사용합니다.
- 화면 전용 컴포넌트는 페이지 근처, 공용 UI는 `src/components`에 둡니다.
- 세부 컨벤션은 [AGENTS.md](AGENTS.md)를 따릅니다. 과거 목업 설명은 실제 코드 연결 상태와 함께 확인합니다.

## 검증과 빌드

```powershell
npm run lint
node --test tests/ownerVoiceSession.test.mjs
npm run build
npm run start
```

`start`는 빌드 결과를 실행합니다. 2026-12-03 점검에서 lint·프로덕션 빌드·음성 세션 테스트 9개가 통과했습니다. 실제 마이크·브라우저 통합 동작, 외부 AI 응답, 서버 권한 정책 전체는 별도 검증이 필요합니다.
