# EVERME 백엔드

Java 21·Spring Boot 기반 API 서버입니다. 전체 구현 상태는 [루트 README](../README.md)를 참고합니다.

분석 refresh는 영속 백그라운드 작업으로 등록합니다. 신규 DB는 `db/sql/analysis-jobs.sql`, 기존 3개 테이블 버전을 적용한 DB는 `db/sql/analysis-jobs-merge-items.sql`을 서버 중지 후 수동 적용합니다. 계정별 실행 순서, 재시작 복구, 작업 상태 API와 양방향 도넛은 [분석·평가 작업](docs/ANALYSIS_JOBS.md)을 참고합니다.

대화의 원문·문맥 검색과 LLM 검색 도구는 `ConversationKnowledgeService`에서 처리합니다. 스키마 적용, 전체 이력 전환, 기능 플래그와 실제 AI 검증 명령은 [대화 지식 검색](docs/KNOWLEDGE_SEARCH.md)을 참고합니다. 기존 `vector_store`는 이번 전환에서도 유지합니다.

## 실행 준비

- JDK 21과 PostgreSQL·pgvector를 준비합니다. Gradle Wrapper를 사용합니다.
- `src/main/resources/application.properties`의 데이터소스를 실행 환경에 맞게 설정합니다. `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`로 덮어쓸 수 있습니다.
- `design/everme.sql`, `design/everme.dbml`, `design/everme.dbdiagram`은 스키마 참고 자료입니다. 실행 DB와 비교하고 필요한 변경만 적용합니다. 대화 메모리 테이블도 필요합니다.
- 벡터 저장소는 `session_messages`, `vector_store`를 사용합니다. 현재 1536차원이며 `initializeSchema(false)`로 자동 스키마 생성을 끕니다. 임베딩 모델 변경 시 차원 호환성을 확인합니다.

## 외부 서비스 설정

| 환경 변수 | 용도 |
| --- | --- |
| OPENAI_API_KEY | AI 응답·분석·임베딩·음성 호출 |
| JWT_SECRET_KEY | JWT 서명 키. HMAC 키 길이 요건을 충족해야 함 |
| MAIL_USERNAME, MAIL_PASSWORD | 이메일 확인·계정 메일용 SMTP 인증 |
| FRONTEND_URL | 프론트엔드 주소 |
| GOOGLE_CLIENT_ID, GOOGLE_CLIENT_SECRET, GOOGLE_REDIRECT_URI | Google OAuth |
| SESSION_COOKIE_SECURE | HTTPS 환경의 보안 쿠키 |
| AI_OPENAI_BASE_URL | AI API 주소 재정의 |
| AI_ANSWER_MODEL, AI_GENERATION_MODEL, AI_ANALYSIS_MODEL | 답변·생성·분석 모델 |
| AI_EMBEDDING_MODEL, AI_REALTIME_MODEL, AI_TRANSCRIPTION_MODEL | 임베딩·실시간 음성·음성 인식 모델 |

기본값과 reasoning 설정은 `application.properties`를 확인합니다. 모델명은 프로젝트 설정이며 현재 API 지원 여부를 보증하지 않습니다. 실제 호출 전 공식 사양과 계정 사용 권한을 확인합니다. 키·비밀번호는 문서나 커밋에 넣지 않습니다.

```powershell
.\gradlew.bat bootRun
```

기본 포트는 8080이며 일반 개발 실행은 기본 프로필을 사용합니다.

## 구조

| 패키지 | 역할 |
| --- | --- |
| controller | HTTP 입력 검증·응답 구성·인증 주체 연결 |
| service | 업무 처리·트랜잭션 |
| dao | MyBatis 인터페이스 |
| entity, dto | DB 행과 요청·조회 데이터 모델 |
| ai | AI 통신·출력 스키마·도구 콜백 |
| prompt, support | 프롬프트·분석 카탈로그·근거·주장 검증 |
| conf, common, exception | 설정·공통 처리·예외 처리 |

SQL은 `src/main/resources/mybatis/mapper`에 있고 `mybatis_config.xml`에서 등록합니다. 분석 카탈로그는 `src/main/resources/analysis/catalog.json`입니다. 변경 시 [AGENTS.md](AGENTS.md)를 적용합니다.

## 주요 서비스와 경로

- `OwnerConversationService`: 대화 생성·저장, 기록·주제·정정·재생성 관리. 컨트롤러 기본 경로 `/api/owner`.
- `OwnerConversationService`는 dev의 대화·스트리밍·음성 처리를 유지하고 저장 후 문맥 동기화와 영속 분석 작업 등록을 비동기로 수행합니다. 분석·평가는 `AnalysisJobService`가 처리하며 `OwnerDialogueService`는 수동 작업 등록을 위임합니다.
- `AnalysisService`: 대화 구간 분석, 프로필 조회·초기화·점수 병합·저장.
- `AssessmentService`: 프로필 정보 충분성 평가, 전체·영역별 평가 저장, 평가·통계·추천 질문 조회. 최초 평가는 분석·반영된 대화가 20쌍 이상일 때, 이후 평가는 마지막 평가 이후 회원 전체에서 20쌍 이상 새로 반영됐을 때 실행합니다. 잔여 대화의 분석·저장은 유지하며, 평가 스냅샷에 반영 원문 ID를 저장해 다음 기준으로 사용합니다. 이전 스냅샷은 마지막 평가 근거 ID 이후 원문을 신규로 취급합니다.
- `AnalysisController`: `/api/analysis/refresh` 수동 갱신, `/api/analysis/{domain}/elements` 영역별 요소 점수 조회.
- `CloneController`: `/api/clone` 대시보드 조회, `/api/viewer/clones` 이용 가능한 클론 목록 조회.
- `InvitationService`: `/api/invitation`, `/api/invitation/viewer` 등록·조회·수락·거절. 수락과 권한 부여는 같은 트랜잭션.
- `ConversationAccessService`: 활성 클론 권한·대화 참여자 확인.
- `CloneConversationService`: `/api/viewer` 시작·현재 이력·질문·출처 조회. 검색 근거와 문장별 사실·추론 검증.
- `MemoryService`, `CloneTools`: 소유자·이용자 범위와 접근 등급에 따른 검색·도구 조회.
- `JwtService`, `ApiMemberContext`: JWT 서명·만료, 활성 로그인 세션·회원 확인.

`AccessController`의 권한 관리·철회·그룹·접근 이력은 빈 메소드입니다. `ViewerConversationController`에도 목록·제목 변경·삭제·음성 등 미구현 경로가 남아 있습니다. 출처 조회는 현재 등급을 재검사하지만 과거 답변·요약·문맥을 통한 민감정보 재노출은 보완 대상입니다.

## 대화 서비스 변경 이력

- `791c3ea` (2026-12-01): `OwnerDialogueService`를 삭제하고 `OwnerConversationService`에 통합.
- `04ff31e` (2026-12-02): 대화 기능·대시보드 병합에서 분석·평가 조율을 `OwnerDialogueService`로 다시 분리. 현재 두 서비스가 함께 존재합니다.

## 검증

```powershell
.\gradlew.bat test --console=plain
```

2026-12-03 점검에서 컴파일·테스트 4개가 통과했습니다. 컨텍스트 로딩 1개와 `MapperCompatibilityTests`의 회원 `information` 조회·문맥 요약 엔티티 매핑 검증 2개입니다. 추가로 로컬 HTTP 서버를 이용해 재시도 대기 중 인터럽트가 추가 요청을 막는지 검증합니다. 매퍼 검증은 설정된 PostgreSQL에 읽기 전용 SELECT를 실행하므로 DB 연결이 필요합니다. 실제 AI 호출은 수행하지 않습니다. 개별 기능·권한·동시성 회귀 테스트는 추가 보완이 필요합니다.

## 아키텍처 정리

- 회원 정보 조회는 `member.information`을 사용합니다. 일반 가입 시 초기 저장하며, 대화 분석에 따른 자동 갱신은 아직 없습니다.
- 문맥은 Spring AI의 `Message`로, 문맥 요약은 MyBatis의 `ContextSummaries`로 조회합니다.
- 미사용 실험용 회원 생성·결과 DTO·엔티티·메소드·SQL·프롬프트와 실행 스크립트를 제거했습니다.
- 과거 실험 자료는 `legacy/`에 보관합니다. 일반 소스·매퍼 설정과 연결되지 않으며 실행 스크립트는 제공하지 않습니다.
- 기존 데이터에 남은 `synthetic` 표시는 검색 제외 조건으로 유지합니다.
- AI 호출 중단은 기존 취소 플래그와 작업 스레드 인터럽트를 사용합니다. HTTP 재시도 전과 대기 중에도 인터럽트를 확인합니다.
