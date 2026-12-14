<div align="center">

<img src="frontend/public/everme_logo.svg" width="96" alt="EVERME 로고" />

# EVERME

**나를 이어가는 대화**

<img alt="Java 21" src="https://img.shields.io/badge/Java%2021-ED8B00?style=flat-square" />
<img alt="Spring Boot 3.5.8" src="https://img.shields.io/badge/Spring%20Boot%203.5.8-6DB33F?style=flat-square&logo=springboot&logoColor=white" />
<img alt="Next.js 16.4.6" src="https://img.shields.io/badge/Next.js%2016.4.6-000000?style=flat-square&logo=nextdotjs&logoColor=white" />
<img alt="PostgreSQL · pgvector" src="https://img.shields.io/badge/PostgreSQL%20%C2%B7%20pgvector-4169E1?style=flat-square&logo=postgresql&logoColor=white" />

[Back-end](backend/README.md) · [Front-end](frontend/README.md) · [통합 시연](backend/db/DEMO_SCENARIOS.md)

</div>

## 📝 프로젝트 소개

EVERME는 텍스트·음성 대화로 개인의 경험과 생각을 기록하고, 이를 분석한 AI 클론에 허용된 정보이용자가 질문할 수 있는 웹 서비스입니다. 기록의 소유자는 공유 범위를 관리하고, 정보이용자는 답변의 사실·추론·근거와 불확실성을 확인합니다.

## 🎯 개발 배경과 목표

개인의 취향과 가치관은 일상의 대화에 구체적으로 드러납니다. 그러나 기록이 여러 시점에 쌓이면 필요한 발언을 찾거나, 이후 달라진 생각과 정정을 함께 확인하기 어렵습니다. 사고로 의사를 전달하기 어려운 상황, 일상적인 도움의 범위를 확인하는 상황, 가족의 생전 기억을 돌아보는 상황에서는 발언의 맥락이 특히 중요합니다.

EVERME는 이러한 문제에서 출발해 세 가지 목표를 세웠습니다.

- **대화로 기록하기:** 긴 문서를 작성하는 부담을 줄이고 텍스트와 음성으로 일상을 남깁니다.
- **허용한 범위에서 공유하기:** 개인·그룹별 L1~L4 권한을 검색·답변·출처 조회에 적용합니다.
- **확인 가능한 답변 제공하기:** 기록에 있는 사실과 AI의 추론을 구분하고 근거와 미확인 사항을 보여줍니다.

AI 클론은 기록과 분석 프로필을 기반으로 한 표현이며, 실제 사용자의 현재 의사·법적 동의나 결정을 대신하지 않습니다.

## ✨ 주요 기능

| 사용자 | 구현 기능 |
| --- | --- |
| 사용자 · 기록 소유자 | 텍스트·음성 대화, 기록 조회·제목 변경·발언 정정·논리 삭제·내보내기 |
| 사용자 · 기록 소유자 | 분석·평가 수동 실행, 작업 진행률, 클론 대시보드, 성향 요소별 점수·근거 확인 |
| 사용자 · 기록 소유자 | 정보이용자 초대, 개인·그룹 권한 설정·철회, 접근 이력 조회 |
| 정보이용자 | 초대 수락·거절, 이용 가능한 클론 목록, AI 대변인과 텍스트·음성 대화 |
| 정보이용자 | 사실·추론 구분, 응답 근거·출처·신뢰도 확인 |
| 공통 | 이메일 가입·로그인, 이메일 확인, Google OAuth, 비밀번호 재설정·계정 복구, 보안·AI 설정 |

**AI 클론**은 사용자의 기록과 분석 결과이며, **AI 대변인**은 정보이용자가 그 클론에 질문하는 대화 기능입니다.

## 🖥️ 화면 구성

| 사용자 대화 | 클론 대시보드 | 정보이용자 관리 | AI 대변인 |
| :---: | :---: | :---: | :---: |
| 텍스트·음성 기록과 정정 | 분석·평가 진행률과 성향 근거 | 초대·개인/그룹 권한·접근 이력 | 질문·답변·사실/추론·응답 근거 |
| `/owner/chat` | `/owner/clone` | `/owner/members` | `/viewer/chat` |

각 화면의 경로와 동작은 [프론트엔드 README](frontend/README.md)에 정리했습니다.

## 🔄 서비스 이용 흐름

1. 사용자가 가입·로그인하고 AI와 일상을 대화합니다.
2. 사용자 발언의 민감도와 이유를 대화 응답 생성 단계에서 분류·저장합니다.
3. 사용자가 분석을 실행하면 누적 대화의 분석·평가 작업이 등록되고 진행률이 전달됩니다.
4. 사용자가 정보이용자를 초대하고 개인·그룹별 공개 범위를 설정합니다.
5. 초대를 수락한 정보이용자가 클론을 선택해 질문합니다.
6. 서버가 권한 범위 안에서 기록·프로필을 검색하고 답변과 근거를 제공합니다.
7. 사용자는 접근 이력을 확인하고 권한을 조정합니다.

## 🎬 통합 시연

| 시나리오 | 시연 내용 | 핵심 확인 |
| --- | --- | --- |
| 의료 · 김민준 | 사고 전 가치관과 치료 관련 조건부 의향 조회 | 과거 발언·조건과 현재 미확인 사항 구분 |
| 생활·재산·돌봄 · 이정희 | 은행 동행, 주거·돌봄 선호와 정정 발언 조회 | 도움 요청과 위임, 고려와 동의 구분 |
| 추억 · 박서연 | 유가족이 생전 취향과 가족의 추억 조회 | 취향 변화·정정·계획과 실제 경험 구분 |

시연 데이터는 허구입니다. 질문·발표 순서는 [통합 시연 설명](backend/db/DEMO_SCENARIOS.md)에 정리했습니다. 시나리오 구성은 진단·법적 효력이나 실제 서비스 정확도를 입증하는 평가 결과가 아닙니다.

## 🗂️ APIs

회원·소유자 대화·대변인·초대·권한·분석 API를 제공합니다.

[API 안내](backend/docs/API_ENDPOINTS.md) · [백엔드 기능별 경로](backend/README.md#apis)

실제 HTTP 메소드·요청 필드·인증 조건은 Controller와 요청 DTO를 기준으로 확인합니다.

## ⚙️ 기술 스택

버전은 저장소 설정 기준입니다.

| 영역 | 기술 |
| --- | --- |
| Frontend | Next.js 16.4.6, React 19.3.0, Tailwind CSS 4.3.3, Axios |
| Backend | Java 21, Spring Boot 3.5.8, MyBatis 3.0.5, Gradle Wrapper |
| AI | Spring AI 1.1.8, OpenAI API, 구조화 출력, RAG, Tool Calling, 실시간 음성 |
| Database | PostgreSQL, pgvector, JSONB |
| 인증·통신 | JWT, Google OAuth, SMTP, SSE |

모델은 기능별 환경 변수로 지정합니다. 외부 모델의 현재 지원 여부는 실행 환경에서 별도로 확인합니다.

## 🛠️ 프로젝트 아키텍처

```mermaid
flowchart LR
    U[사용자 / 정보이용자] --> F[Next.js 웹 클라이언트]
    F -->|프록시 /backend| B[Spring Boot API]
    B --> A[회원 인증 · 개인/그룹 접근 통제]
    A --> C[대화 · RAG · Tool Calling]
    A --> J[분석 · 평가 작업]
    C --> D[(PostgreSQL · pgvector)]
    J --> D
    C --> M[외부 AI API]
    J --> M
    B --> E[SMTP · Google OAuth]
```

- **대화:** `OwnerConversationService`가 소유자 답변 생성을, `SessionService`가 소유자·대변인 대화방·기록 관리를 담당합니다.
- **분석:** `AnalysisJobService`가 영속 작업과 실행 순서를 관리하며 `AnalysisService`·`AssessmentService`가 프로필 반영·충분성 평가를 수행합니다. 분석은 버튼 요청으로 시작하고 진행률은 SSE로 전달합니다.
- **검색·답변:** `ConversationKnowledgeService`·`CloneTools`가 원문·문맥·장기기억·프로필 조회를 연결하고, `ViewerConversationService`가 답변과 근거를 처리합니다.
- **접근 통제:** JWT·로그인 세션·회원 상태와 현재 클론 권한을 확인합니다. 저장된 답변·출처·음성도 해당 경로의 현재 공개 범위를 검사합니다.

### 데이터와 답변의 구분

| 구분 | 처리 원칙 |
| --- | --- |
| 민감도 | 사용자 대화에서 L1~L4와 이유를 판정·저장. 미판정 자료는 보수적으로 L4 처리 |
| 분석 프로필 | 7개 성향 영역·총 140개 요소. 원문 사실과 구분되는 추정 자료 |
| 검색 | 소유자·이용자 범위, 활성 상태, 허용 등급을 기준으로 조회 |
| 답변 | 사실·추론·출처를 구분하고 부족·충돌·미확인 내용을 표시하도록 검증 |
| 권한 변경 | 이후 이용·출처 조회 등에 현재 권한 적용. 기존 대화 요약은 별도 보존 정책 적용 |

## 🤔 기술적 과제와 처리 방식

| 기술적 과제 | 적용한 처리 | 구현·설계 참고 |
| --- | --- | --- |
| 허용 범위를 넘는 기록 사용 방지 | 개인·그룹 등급과 현재 클론 권한을 검색·도구·출처 조회 단계에서 확인 | [접근 통제 서비스](backend/src/main/java/com/example/everme/access/service/ConversationAccessService.java) |
| 대화 저장과 분석 작업의 분리 | 영속 작업·고정 입력·실행 권한을 관리하고 버튼으로 시작·재개 | [분석·평가 정책](backend/docs/ANALYSIS_JOBS.md) |
| 기록과 추론의 혼동 | 구조화된 답변·근거를 처리하고 사실·추론·신뢰도를 구분해 표시 | [대변인 서비스](backend/src/main/java/com/example/everme/conversation/service/CloneConversationService.java) |
| 검증되지 않은 음성 재생 | 저장·검증된 답변에 연결된 음성 재생과 취소 처리 | [음성 테스트](frontend/tests/segmentedAudioPlayback.test.mjs) |

위 내용은 현재 구현의 처리 방식이며 별도 성능·정확도 수치를 뜻하지 않습니다.

## 🚀 실행 방법

### 준비

JDK 21, Node.js·npm, PostgreSQL·pgvector와 DB 스키마가 필요합니다. AI API 키·JWT 서명 키·메일 인증 정보를 준비하고, Google 로그인 사용 시 OAuth 클라이언트를 설정합니다.

[백엔드 안내](backend/README.md)에 따라 신규 스키마와 기존 DB 마이그레이션을 구분해 적용합니다. SQL은 자동 실행되지 않습니다. 데이터소스 기본값은 팀 개발 환경이므로 자신의 DB로 덮어씁니다.

### 백엔드

프로젝트 루트의 PowerShell에서 실행합니다. 아래 값은 실제 환경에 맞추고 비밀값을 커밋하지 않습니다.

```powershell
$env:SPRING_DATASOURCE_URL = 'jdbc:postgresql://localhost:5432/everme'
$env:SPRING_DATASOURCE_USERNAME = '<DB 사용자>'
$env:SPRING_DATASOURCE_PASSWORD = '<DB 비밀번호>'
$env:OPENAI_API_KEY = '<API 키>'
$env:JWT_SECRET_KEY = '<충분한 길이의 JWT 서명 키>'
$env:MAIL_USERNAME = '<SMTP 계정>'
$env:MAIL_PASSWORD = '<SMTP 비밀번호>'
cd backend
.\gradlew.bat bootRun
```

### 프론트엔드

프로젝트 루트에서 새 터미널을 열어 실행합니다.

```powershell
cd frontend
npm ci
npm run dev
```

접속 주소는 **http://localhost:3000**입니다. `/backend/*` 요청을 Next.js가 **http://localhost:8080/**으로 전달합니다. 음성 입력에는 마이크 권한과 지원 브라우저가 필요합니다.

## ✅ 검증

```powershell
# backend 폴더
.\gradlew.bat test --console=plain

# frontend 폴더
npm run lint
node --test tests/ownerVoiceSession.test.mjs tests/ownerReplyStream.test.mjs tests/segmentedAudioPlayback.test.mjs tests/pcmStreamPlayback.test.mjs
npm run build
```

백엔드 테스트에는 DB를 사용하는 매퍼·트랜잭션 검증이 포함됩니다. 자동 테스트·빌드 통과와 실제 브라우저·마이크·외부 AI·전체 권한 정책의 통합 검증은 구분합니다. 모델 호출은 비용이 발생하며, 정확도·성능 수치는 별도 평가 없이 보장하지 않습니다.

## 📂 프로젝트 문서

| 경로 | 내용 |
| --- | --- |
| [backend](backend/README.md) | API·대화·분석·검색·권한 구현과 서버 실행 |
| [frontend](frontend/README.md) | 화면·공유 UI·상태 관리와 클라이언트 실행 |
| [DB 설계](backend/db/everme.dbml) | 테이블·컬럼·관계 |
| [DB SQL](backend/db/sql) | 스키마·수동 마이그레이션·시연 데이터 |
| [API 안내](backend/docs/API_ENDPOINTS.md) | API 상세 참고. 최종 계약은 Controller·요청 DTO 기준 |
| [분석·평가](backend/docs/ANALYSIS_JOBS.md) | 영속 작업·재개·평가 기준 |
| [지식 검색](backend/docs/KNOWLEDGE_SEARCH.md) | 색인·검색·운영 명령 |
| [음성 흐름](backend/docs/OWNER_REALTIME_VOICE.md) | 실시간 음성 구성 |
| [성능 측정](backend/scripts/bench/README.md) | 대변인 응답 시간 측정 도구 |
| [협업 지침](AGENTS.md) | 기능 담당과 개발 원칙 |

## 💁 프로젝트 팀원

| 팀원 | 담당 기능 |
| :---: | --- |
| 김예훈 | 초대·개인/그룹 권한, AI 대변인, RAG·Tool Calling, 사실·추론·근거·불확실성, 접근 통제 |
| 도호영 | 대화 분석·정보 분류, 민감도 정책, RDB·벡터 저장, 정보 갱신·충돌 관리, 클론 생성 |
| 이민형 | 회원·인증·사용자 관리, 텍스트·음성 대화, 대화 기록·개인화 문맥 |

---

[README 구성 템플릿](https://github.com/yewon-Noh/readme-template)을 EVERME의 구현과 문서 용도에 맞게 적용했습니다.
