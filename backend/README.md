<div align="center">

<img src="../frontend/public/everme_logo.svg" width="96" alt="EVERME 로고" />

# EVERME Back-end

**나를 이어가는 대화**

<img alt="Java 21" src="https://img.shields.io/badge/Java%2021-ED8B00?style=flat-square" />
<img alt="Spring Boot 3.5.8" src="https://img.shields.io/badge/Spring%20Boot%203.5.8-6DB33F?style=flat-square&logo=springboot&logoColor=white" />
<img alt="MyBatis 3.0.5" src="https://img.shields.io/badge/MyBatis%203.0.5-333333?style=flat-square" />
<img alt="Spring AI 1.1.8" src="https://img.shields.io/badge/Spring%20AI%201.1.8-6DB33F?style=flat-square" />

[프로젝트 소개](../README.md) · [API 안내](docs/API_ENDPOINTS.md) · [DB 설계](db/everme.dbml)

</div>

## 📝 소개

Java 21·Spring Boot 기반 API 서버입니다. 제품 배경과 통합 흐름은 [프로젝트 소개](../README.md)를 참고합니다.

<a id="apis"></a>

## 🗂️ APIs

| 기능 | 주요 클래스 | 경로 |
| --- | --- | --- |
| 회원·설정 | `MemberController`, `MemberService`, `EvermeSettingsService` | `/api/member` |
| Google 연동 | `GoogleOAuthController`, `GoogleOAuthService` | `/api/member/oauth/google` |
| 소유자 답변·정정·재생성 | `OwnerConversationService` | `/api/owner` |
| 소유자·대변인 대화방 세션·이력·제목·삭제·내보내기 | `SessionService` | `/api/owner`, `/api/viewer` 및 회원 내보내기 흐름 |
| 음성 입력·답변 음성(PCM 스트리밍) | `VoiceService` | `/api/owner/voice-input`, `/api/viewer/voice-input`, `.../messages/{messageId}/audio` |
| 클론 대시보드·목록 | `CloneController`, `AssessmentService` | `/api/clone`, `/api/viewer/clones` |
| 분석 등록·최근 작업·SSE·요소 점수 | `AnalysisController`, `AnalysisJobService`, `AnalysisService` | `/api/analysis` |
| 초대 | `InvitationController`, `InvitationService` | `/api/invitation` |
| 개인·그룹 권한·이력 | `AccessController`, `AccessService`, `AccessHistoryService` | `/api/access` |
| 대변인 답변·이력·문맥·출처 | `ViewerConversationController`, `ViewerConversationService` | `/api/viewer` |
| 검색·도구 | `ConversationKnowledgeService`, `CloneTools` | 서버 내부 검색·Tool Calling |

세부 메소드·입력은 Controller와 요청 DTO를 기준으로 확인합니다. [API 안내](docs/API_ENDPOINTS.md)는 탐색용 문서입니다.

### 민감도·분석·평가

- 민감도 분류 지침은 `OwnerPrompts.USER_MESSAGE_CLASSIFICATION`에 있습니다. 사용자 대화 응답 생성 시 판정하고 메시지의 `classification`·`access_level`에 저장합니다.
- 성향 분석·충분성 평가는 별도 단계입니다. 새 대화 저장만으로 분석 작업을 자동 등록하지 않으며 버튼 요청으로 시작·재개합니다.
- `AnalysisJobService`는 `analysis_jobs`·`analysis_job_items`에 입력·진행률·실행 권한을 저장합니다. 브라우저 SSE 종료가 분석 취소를 뜻하지 않습니다.
- 평가 경계는 최대 100쌍이며 마지막 20~99쌍도 평가하고 20쌍 미만은 이월합니다. 점수는 정보 충분성 평가이며 의료·법률 판단이나 사용자 재현 정확도의 보증이 아닙니다.

자세한 재개·실패·정산 정책은 [분석·평가 작업](docs/ANALYSIS_JOBS.md)을 참고합니다.

### 권한·근거·문맥

- `ApiMemberContext`·`JwtService`가 JWT와 로그인 세션·회원 상태를 확인합니다.
- 초대 수락과 접근 권한 부여는 같은 트랜잭션에서 처리합니다. 개인 등급은 그룹 상한을 넘지 않게 검증하며, 그룹 하향 시 초과하는 활성 권한·대기 초대 등급도 낮춥니다.
- `ConversationAccessService`가 현재 클론 접근과 대화 참여자를 검사합니다. 검색·도구·출처·저장 답변·음성은 각 단계의 현재 접근 조건을 적용합니다.
- 현재 권한 하향만으로 기존 대화 요약을 제거하지 않습니다. 메시지 삭제 시 파생 요약을 무효화하고 남은 원문으로 재구성합니다.
- `MemberDataService`는 명시적 기억 저장과 병합 등을, `SessionService`는 소유자·대변인 대화방 이력·내보내기를 담당합니다. 삭제한 `MemoryService`나 `OwnerDialogueService`를 전제로 기능을 추가하지 않습니다.

## ⚙️ 기술 스택

| 구분 | 구성 |
| --- | --- |
| 언어·프레임워크 | Java 21 · Spring Boot 3.5.8 |
| 데이터 접근 | MyBatis 3.0.5 · PostgreSQL JDBC · pgvector |
| AI | Spring AI 1.1.8 · 구조화 출력 · RAG · Tool Calling |
| 인증·외부 연동 | JWT · Google OAuth · SMTP |
| 빌드·테스트 | Gradle Wrapper · JUnit · Spring Boot Test |

## 🛠️ 프로젝트 아키텍처

Controller → Service → Dao → PostgreSQL 흐름이며 SQL은 MyBatis XML로 관리합니다.

| 패키지 | 책임 |
| --- | --- |
| `member` | 회원·인증·JWT·OAuth·설정·복구, 명시적 기억 저장 |
| `conversation` | 소유자·대변인 대화, 세션·메시지, 음성, 문맥·RAG·출처 |
| `clone` | 원문 분석, 프로필, 충분성 평가, 영속 작업·대시보드 |
| `access` | 초대·개인/그룹 권한·접근 통제·접근 이력 |
| `ai` | AI 통신·구조화 출력 스키마·모델 어댑터 |
| `conf`, `common`, `exception` | Spring 설정·공통 처리·예외 |

## 🤔 기술적 과제와 처리 방식

| 과제 | 현재 처리 |
| --- | --- |
| 대화에서 민감도를 분류하되 성향 분석과 혼동하지 않기 | OwnerPrompts의 분류 지침을 사용자 응답 생성에 포함하고 메시지에 등급·이유 저장 |
| 긴 분석 요청의 연결 종료·재시도 | DB 작업 입력·진행률·실행 권한을 저장하고 SSE와 실행 수명을 분리 |
| 대화·기록 관리 책임 분리 | 답변 생성은 OwnerConversationService, 소유자·대변인 이력·세션·내보내기는 SessionService |
| 권한 하향 이후 출처 노출 | 현재 접근 범위를 조회 단계에서 다시 확인. 요약 보존은 별도 정책 적용 |

## 🚀 실행 준비

1. JDK 21과 PostgreSQL·pgvector를 준비합니다. Gradle Wrapper를 사용합니다.
2. 신규 DB는 `db/sql/everme.sql`을 기준으로 스키마를 준비하고, 분석 작업용 `db/sql/analysis-jobs.sql`을 확인·적용합니다. 기존 DB에는 전체 생성 SQL을 재실행하지 않습니다.
3. 기존 분석 작업 3테이블 구조를 전환할 때는 서버를 중지하고 `db/sql/analysis-jobs-merge-items.sql`을 사용합니다. 이미 전환된 DB에 중복 적용하지 않습니다.
4. 지식 검색 스키마와 실행 DB의 일치 여부를 확인합니다. `db/sql/knowledge-search.sql`과 [지식 검색 안내](docs/KNOWLEDGE_SEARCH.md)를 참고합니다.
5. 데이터소스와 외부 서비스 환경 변수를 지정한 뒤 서버를 실행합니다. 마이그레이션과 시나리오 SQL은 자동 실행되지 않습니다.

DB 설계는 `db/everme.dbml`·`db/everme.dbdiagram`, 생성 SQL은 `db/sql/everme.sql`입니다. `conversation_starters`·`clone_validation_cases`는 현재 생성 SQL과 설계에서 제거되어 있습니다. 추천 질문은 별도 두 테이블 없이 기존 평가·대화 흐름에서 제공합니다.

벡터 저장소는 `session_messages`·`vector_store` 및 문맥 검색용 `conversation_search_documents`를 사용합니다. 벡터 차원은 현재 1536이며 자동 벡터 스키마 생성을 끕니다. 모델 변경 시 실제 차원을 확인합니다.

## 🔐 환경 변수와 서버 실행

환경 변수는 서버를 실행할 터미널에서 설정합니다. 데이터소스 기본값은 팀 개발 DB이므로 개인 환경에서는 반드시 덮어씁니다.

| 변수 | 용도 |
| --- | --- |
| `SPRING_DATASOURCE_URL` | PostgreSQL JDBC 주소 |
| `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | DB 접속 계정 |
| `OPENAI_API_KEY` | 답변·분석·임베딩·음성 API 인증 |
| `JWT_SECRET_KEY` | JWT 서명 키. HMAC 알고리즘이 요구하는 길이 충족 |
| `MAIL_USERNAME`, `MAIL_PASSWORD` | SMTP 이메일 확인·복구·보안 메일 |
| `FRONTEND_URL` | 기본 `http://localhost:3000` |
| `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, `GOOGLE_REDIRECT_URI` | Google OAuth. 기본 콜백 `/api/member/oauth/google/callback` |
| `SESSION_COOKIE_SECURE` | HTTPS 환경의 보안 쿠키 설정 |
| `AI_OPENAI_BASE_URL` | AI API 주소 재정의 |
| `AI_ANSWER_MODEL`, `AI_GENERATION_MODEL`, `AI_ANALYSIS_MODEL` | 답변·생성·분석 모델 |
| `AI_EMBEDDING_MODEL`, `AI_REALTIME_MODEL`, `AI_TRANSCRIPTION_MODEL` | 임베딩·실시간 음성·전사 모델 |
| `AI_GENERATION_REASONING_EFFORT`, `AI_ANALYSIS_REASONING_EFFORT`, `AI_SUMMARY_REASONING_EFFORT`, `AI_ANSWER_REASONING_EFFORT` | 단계별 추론 수준 |

설정명과 기본값의 기준은 `src/main/resources/application.properties`입니다. 모델명은 프로젝트 설정이며 현재 API 지원 보증이 아닙니다. 비밀값을 문서·커밋·공유 로그에 넣지 않습니다.

```powershell
# backend 폴더에서, 필요한 환경 변수 지정 후
.\gradlew.bat bootRun
```

기본 포트는 8080입니다. 색인을 중지한 개발 실행은 다음과 같습니다.

```powershell
.\gradlew.bat bootRun --args="--knowledge.index.enabled=false"
```

`knowledge.search.enabled`·`knowledge.index.enabled`는 각각 지식 검색·색인을 제어하며 기본값은 소스의 `@Value` 설정을 확인합니다. 색인에는 실제 AI 호출 비용이 발생할 수 있습니다.

## 💾 SQL·시연 데이터

- 매퍼: `src/main/resources/mybatis/mapper/`, 등록: `mybatis/mybatis_config.xml`
- 성향 카탈로그: `src/main/resources/analysis/catalog.json` — 7개 영역·140개 요소
- [통합 시연](db/DEMO_SCENARIOS.md), [생활·재산·돌봄 자료](db/scenario-02-README.md), [추억 자료](db/scenario-03-README.md)
- 시연 SQL은 수동 적용하며 계정·스키마·색인 상태를 먼저 확인합니다. 허구 원문은 초기 pending/L4이고 분석·평가 결과를 직접 주입하지 않습니다.
- 로컬 덤프는 `db/dump/`에서 관리하며 Git 제외 여부는 루트 `.gitignore`를 확인합니다. 백업 파일과 비밀값을 소스 배포에 포함하지 않습니다. 과거 덤프의 스키마는 현재 설계와 다를 수 있습니다.

## ✅ 검증과 빌드

```powershell
.\gradlew.bat test --console=plain
.\gradlew.bat bootJar
```

테스트에는 모의 AI·HTTP 검증과 실제 DB의 매퍼·트랜잭션 검증이 포함됩니다. DB 테스트는 독립 스키마와 롤백을 사용하는 사례도 있으므로 읽기 전용 계정만으로 충분하다고 가정하지 않습니다. 실행 전 테스트 구현과 대상 DB를 확인합니다. 외부 AI·마이크·브라우저 통합 동작은 별도 검증 대상입니다.

개발 컨벤션은 [AGENTS.md](AGENTS.md), 대변인 응답 성능 측정은 [bench 안내](scripts/bench/README.md)를 참고합니다.

## 💁 프로젝트 팀원

| 팀원 | 담당 기능 |
| :---: | --- |
| 김예훈 | 초대·개인/그룹 권한, AI 대변인, RAG·Tool Calling, 사실·추론·근거·불확실성, 접근 통제 |
| 도호영 | 대화 분석·정보 분류, 민감도 정책, RDB·벡터 저장, 정보 갱신·충돌 관리, 클론 생성 |
| 이민형 | 회원·인증·사용자 관리, 텍스트·음성 대화, 대화 기록·개인화 문맥 |

---

[README 구성 템플릿](https://github.com/yewon-Noh/readme-template)을 EVERME의 구현과 문서 용도에 맞게 적용했습니다.
