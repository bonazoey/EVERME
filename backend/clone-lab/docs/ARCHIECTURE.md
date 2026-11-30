# Clone Lab 프로젝트 구조와 아키텍처

Clone Lab은 사용자 대화 생성·분석·누적 저장과 대변인 답변을 검증하는 실험 환경이다. 기본 흐름은 **화면 → Controller → Service → Dao → DB**이며, AI 연동·Spring 설정·공통 기능은 별도 패키지로 분리한다. 실험 API와 화면은 `clone-lab` 프로필에서 활성화한다.

## Java 패키지 구조

기준 경로: `backend/src/main/java/com/example/everme/lab/`

회원 식별은 이메일 문자열이다. 회원 Entity와 DAO는 일반 백엔드의 `com.example.everme.entity.Member`, `com.example.everme.dao.MemberDao`를 공유한다. 별도 Users Entity와 LabUserDao는 제거했다. 회원·Lab 접속 DB가 실제로 통합된 상태는 아니며, 현재 소스 실행에는 이메일 기반 DB 구조 적용이 선행되어야 한다.

```text
lab/
├─ controller/                        # HTTP 요청·응답
│  ├─ LabMemberController.java          # 사용자 생성·조회 API
│  ├─ LabOwnerConversationController.java # 사용자 대화 생성·입력·조회 API
│  ├─ LabCloneConversationController.java # 정보이용자 대화·답변 API
│  ├─ LabAnalysisController.java      # 분석 실행·저장 API
│  ├─ LabProfileController.java       # 누적 프로필 조회 API
│  ├─ LabRunController.java           # 자동 실행·상태·중단·재개 API
│  ├─ LabExperimentController.java    # 카탈로그·설정·내보내기·모델 점검 API
│  ├─ LabPageController.java          # owner/viewer HTML과 CSS·JS 제공
│  └─ LabErrorHandler.java            # 예외를 HTTP 오류 응답으로 변환
│
├─ dto/                               # API 요청 데이터와 입력 검증
│  ├─ MemberRequest.java                # 테스트 사용자 생성
│  ├─ TopicRequest.java               # 대화 주제 입력
│  ├─ OwnerMessageRequest.java        # 사용자 직접 메시지 입력
│  ├─ SessionRequest.java             # 정보이용자 대화 시작
│  └─ QuestionRequest.java            # 대변인에게 질문
│
├─ service/                           # 핵심 업무 처리
│  ├─ LabMemberService.java             # 사용자 생성·조회·존재 확인
│  ├─ LabOwnerConversationService.java # 사용자 대화 생성·입력·저장·조회
│  ├─ LabCloneConversationService.java # 정보이용자 대화·대변인 답변
│  ├─ LabAnalysisService.java         # 수동·자동 분석과 원자적 저장
│  ├─ LabProfileService.java          # 분야별 프로필 조회·점수 계산·갱신
│  ├─ LabContextService.java          # 최근 대화·요약·ChatMemory 관리
│  ├─ LabMemoryService.java           # 장기기억 보관·범위별 RAG·임베딩 보완
│  ├─ LabRunService.java              # 자동 실행 시작·중단·재개·복구
│  └─ LabExperimentService.java       # 실험 설정·내보내기·평가
│
├─ support/                           # 업무에 종속된 협력 객체
│  ├─ LabPipeline.java                # 자동 실행 서비스의 내부 병행 작업자
│  ├─ LabMessageWriter.java           # 사용자·정보이용자 원문 저장 협력 객체
│  ├─ LabCatalog.java                 # 140개 요소 명세 로딩·분석용 축소
│  ├─ LabValidation.java              # 분석 결과·점수 범위·근거 검증
│  └─ LabAnswerEvidence.java          # 답변 출처·자료 확인 현황 검증
│
├─ dao/                               # DB 접근
│  ├─ LabSessionDao.java              # 대화방·참여자·분석 JSON
│  ├─ LabMessageDao.java              # 원문·임베딩·처리 상태
│  ├─ LabContextDao.java              # ChatMemory·요약
│  ├─ LabMemoryDao.java               # 장기기억 저장·조회
│  ├─ LabProfileDao.java              # 7개 분야 프로필
│  └─ LabRunDao.java                  # 자동 실행 상태·결과
│
├─ ai/                                # 모델 호출과 도구
│  ├─ LabAi.java                      # AI 기능 호출 인터페이스
│  ├─ OpenAiLabClient.java            # 생성·분석·답변·임베딩 호출 구현
│  ├─ LabCloneTools.java              # 기억 검색·분석 프로필 조회 도구
│  ├─ LabSchemas.java                 # 모델 출력 JSON Schema
│  ├─ LabResponsesChatModel.java      # Responses API용 ChatModel 구현
│  ├─ LabResponsesOptions.java        # Responses 호출 옵션
│  ├─ LabAiTransport.java             # HTTP 통신·재시도·오류 기록
│  ├─ LabAiLogFormatter.java          # LLM 요청·응답 로그 포맷
│  └─ LabCallContext.java             # 실행 ID·구간 등 호출 추적 정보
│
├─ config/                            # Spring Bean 구성
│  ├─ LabConfiguration.java           # 카탈로그·스키마 초기화·실행 복구
│  ├─ LabAiConfiguration.java         # 모델·ChatClient·Advisor 설정
│  ├─ LabChatMemoryConfiguration.java # JDBC ChatMemory 설정
│  └─ LabVectorConfiguration.java     # 벡터 저장소 설정
│
├─ prompt/
│  └─ LabPrompts.java                 # 단계별 고정 프롬프트
│
└─ common/
   ├─ LabException.java               # 실험 기능 공통 예외
   ├─ LabJson.java                    # Map·List 기반 JSON 처리
   ├─ LabSqlIdentifiers.java          # SQL 테이블·컬럼 식별자 검증
   ├─ LabVectors.java                 # 임베딩 배열의 DB 벡터 문자열 변환
   └─ LabTiming.java                  # 단계별 처리 시간 기록
```

## 리소스 구조

기준 경로: `backend/src/main/resources/clone-lab/`

```text
clone-lab/
├─ owner.html      # 사용자 대화 생성·직접 입력·분석·저장 화면
├─ viewer.html     # 대변인 질문·답변·출처 확인 화면
├─ lab.js          # 초기 조회·이벤트 처리·API 호출·화면 갱신
├─ lab.css         # 두 화면의 공통 스타일
├─ catalog.json    # 7개 영역·140개 요소의 전체 명세
└─ schema.sql      # DB 테이블·인덱스 등 초기화 SQL
```

- `owner.html`과 `viewer.html`은 `LabPageController`가 제공한다. CSS·JS도 허용된 파일에 한해 제공하며, `schema.sql`과 `catalog.json`을 정적 파일로 공개하지 않는다.
- `lab.js`는 IIFE 내부에서 화면 상태와 함수를 관리한다. HTML 이벤트 속성에서 필요한 함수만 `window.labUi`로 공개하며, 페이지 진입 시 초기 조회를 실행한다.
- `LabCatalog`는 전체 `catalog.json`을 읽고 분석용 축소 카탈로그를 구성한다. 화면·내보내기용 전체 명세와 모델 입력을 구분한다.
- `schema.sql`은 `lab.initialize-schema=true`일 때 초기화 코드가 실행하며 테스트 DB 구성에도 사용한다. 일반 조회용 SQL이나 자동 마이그레이션 파일은 아니다.

## 호출 흐름

```text
브라우저
 ├─ 화면·파일 요청 → LabPageController → HTML / JS / CSS
 │
 └─ lab.js의 /api/lab 요청
       ↓
    기능별 LabXxxController ← DTO 입력 검증
       ↓
    Service
       ├─ LabCatalog ← catalog.json
       ├─ LabPrompts → AI 호출 지침
       ├─ LabAi → OpenAiLabClient → 모델 API
       ├─ ChatMemory → JDBC 저장소
       ├─ 검색 서비스 → VectorStore
       └─ 데이터 책임별 LabXxxDao (MyBatis 인터페이스) → PostgreSQL
```

각 Service는 담당 기능에 따라 필요한 의존성을 사용한다. 모든 요청이 AI·검색·DB 경로를 전부 거치는 것은 아니다.

MyBatis의 실제 SQL은 `backend/src/main/resources/mybatis/mapper/`의 엔티티별 XML 14개에 있다. 각 XML의 namespace는 담당 `LabXxxDao` 인터페이스에 연결된다. Context와 ContextSummaries XML은 `LabContextDao`, 프로필 XML 7개는 `LabProfileDao`를 공유한다. `mybatis_config.xml`의 기존 14개 XML 등록은 유지하며 XML 로딩으로 해당 DAO가 등록된다. 서비스는 필요한 DAO만 생성자 주입받고 트랜잭션 경계를 유지한다. 프로필 조립·갱신은 `LabProfileService`, JSON 변환은 `LabJson`이 담당한다. ChatMemory와 VectorStore는 각각의 저장소 구현을 통해 DB에도 접근한다.

요청 DTO에서 Entity로의 필드 설정과 처리 결과에서 응답 DTO로의 구성은 Controller 코드에서 직접 수행한다. 별도의 Java 변환 Mapper 클래스는 사용하지 않는다. 현재 내부 DAO 조회의 Map 반환은 유지하며, 모든 DB 반환이 Entity로 전환된 상태는 아니다.

## 주요 처리 과정

| 과정 | 담당 구성 요소 | 역할 |
|---|---|---|
| 사용자 대화 | LabOwnerConversationService, LabMessageWriter | 대화 생성·직접 입력·주제 확정·영구 원문 저장 |
| 대화 분석 | LabAnalysisService, LabProfileService, LabValidation | 관찰 산출·근거 검증·점수 누적과 구간 완료의 원자적 반영 |
| 자동 실행 | LabRunService, LabPipeline | 같은 대화에서 10쌍 단위 생성과 분석·저장을 병행하고 진행 상태 보존 |
| 대화 문맥 | LabContextService, JDBC ChatMemory | 활성 최근 20쌍 유지, 비활성 대화 20쌍 단위 요약, 최근 요약 5개 유지 |
| 장기기억 | LabMemoryService | 보관 조건을 만족한 오래된 사용자 대화를 장기기억으로 복사하고 원문 유지 |
| 대변인 답변 | LabCloneConversationService, LabCloneTools, LabMemoryService | 현재 문맥·요약, 정보이용자 대화 검색, 소유자 최근 대화·장기기억 검색과 성향 조회 |
| 답변 근거 | LabAnswerEvidence | 조회 자료와 실제 인용 자료를 구분하고 화면에 표시할 출처 검증 |

정보이용자 대화는 본인 대화 문맥으로만 사용하며 소유자의 사실·성향 분석·장기기억 근거로 축적하지 않는다. 분석 프로필은 성향·선택 추정을 돕는 자료이며 과거 사실을 만들어내는 근거로 사용하지 않는다.

## 서비스 의존 방향과 저장 경계

- Controller는 사용자·사용자 대화·분석·프로필·대변인 대화·실험·실행 서비스를 목적에 맞게 직접 호출한다. 범용 `LabService`는 사용하지 않는다.
- `LabRunService`는 실행 상태·중단·재개·복구를 관리하고 내부 `LabPipeline`에 실행을 맡긴다. Pipeline은 사용자 대화 서비스로 생성하고 분석 서비스로 구간 분석·저장을 수행한다.
- `LabAnalysisService`는 수동 분석 창과 자동 고정 구간의 입력 차이를 유지하며 공통 검증·프로필 계산을 사용한다. 프로필·근거·원문 상태·구간 완료·실행 진행률은 기존처럼 동일한 짧은 트랜잭션으로 반영한다.
- `LabProfileService`는 요소별 가중치 상한과 반올림을 포함한 점수 병합을 담당한다. `LabValidation`은 분석 근거·범위 검증을 담당한다.
- `LabMemberService`는 사용자 행을 조회할 때 실행 상태를 덧붙이지 않는다. 실행 상태가 필요한 호출자가 `runs`를 명시적으로 조회한다.
- `LabMemoryService`는 소유자 최근 100쌍·정보이용자 현재 세션·소유자 장기기억을 구분해 검색한다. 정보이용자 원문은 장기기억으로 보관하지 않는다.
- 원문 저장은 두 대화 서비스에서 공통 `LabMessageWriter`를 호출한다. 이 객체는 별도 업무 서비스가 아닌 내부 협력 객체이며 기존 세션 검증과 메타데이터 구성을 유지한다.
- 서비스 필드는 `private final`로 주입한다. 다른 서비스의 DAO·JSON 변환기·트랜잭션 객체에 필드 접근으로 의존하지 않는다. 의존 그래프와 내부 작업자의 역할은 `LabServiceBoundaryTests`로 검증한다.

## 개발 자료 위치

### 일반 백엔드 설정 이관

일반 설정은 `com.example.everme.conf`의 `AiConfiguration`, `ChatMemoryConfiguration`,
`VectorConfiguration`, `AnalysisConfiguration`에 복사했다. `!clone-lab` 프로필에서만
활성화되며, 기존 Lab 설정은 `clone-lab` 프로필에서 그대로 사용한다.

일반 AI 설정은 `application.properties`의 `ai.*`와 `AI_*` 환경변수로 관리한다.
API 키와 답변 모델은 중복 `ai.*` 키 없이 `spring.ai.openai.api-key`와
`spring.ai.openai.chat.options.model`을 사용한다. 생성·분석 모델과 단계별 추론 강도는 `ai.*`로 유지한다.
Lab AI 설정은 `application-clone-lab.properties`의 `lab.*`와 `LAB_*` 환경변수로 관리한다.
별도 `application-ai.properties`와 이를 읽던 `@PropertySource`는 제거했다.
API 키는 기존 `OPENAI_API_KEY`를 사용한다. 생성 low, 분석·요약 medium, 답변 추론 강도
미지정 및 기존 모델 기본값을 유지한다.

AI 구현은 일반 `ai` 패키지로 복사했다. 카탈로그는 일반 `support.Catalog`로 이관했으며
전체 카탈로그 리소스는 기존 `clone-lab/catalog.json`을 공유한다. 업무 서비스도 일반 패키지로 복사했다.
일반 ChatMemory·VectorStore·Mapper·동적 프로필 조회는 `public` 스키마를 참조한다.
Lab 전용 설정과 Mapper는 별도 실험 DB의 `clone_lab` 스키마를 유지한다.
이 설정은 DB 접속 정보를 바꾸거나 테이블을 생성하지 않는다. Lab의 스키마 초기화와
자동 실행 복구 ApplicationRunner도 일반 설정에 포함하지 않는다.
일반 컨트롤러는 일반 서비스·DTO·엔티티를 참조하며 일반 서비스는 일반 DAO·AI·support를 사용한다.

일반 `common`에는 `ApiException`, `JsonUtils`, `RunPolicy`, `SqlIdentifiers`,
`Timing`, `AiUsage`, `Vectors`를 복사했다. 기존 `ApiMemberContext`도 유지한다.
일반 API 예외 처리기는 `ApiException`을 처리하며 Lab 예외는 기존 Lab 처리기가 담당한다.

일반 `ai`에는 `Ai`, `OpenAiClient`, `AiTransport`, `AiLogFormatter`,
`AiCallContext`, `ResponsesChatModel`, `ResponsesOptions`, `AiSchemas`, `CloneTools`가 있다.
일반 설정은 새 AI 타입을 참조하고 Lab 설정과 소스는 그대로 보존한다.
`CloneTools`는 일반 기억·프로필 서비스에 연결했으며 일반 환경에서 컴포넌트로 등록한다.

일반 `entity`에는 `Sessions`, `SessionMessages`, `Context`, `ContextSummaries`,
`VectorStore`, `Runs` 및 7개 `Profile*` 엔티티를 복사했다. 기존 `Member`와 Lab 엔티티는 유지한다.
필드·타입·Lombok 설정은 동일하게 보존했다. 기존 Lab 호출부는 유지한다.
MyBatis 자동 별칭은 일반 엔티티 패키지만 등록해 같은 이름의 Lab 엔티티와 충돌하지 않게 한다.

일반 `dao`에는 `SessionDao`, `MessageDao`, `ContextDao`, `MemoryDao`, `ProfileDao`,
`RunDao`를 복사했다. 기존 `MemberDao`와 Lab DAO는 유지한다. 일반 DAO는 `!clone-lab`
프로필에서 활성화하고 Lab DAO는 기존 `clone-lab` 조건을 유지한다.

`mybatis/mapper/`의 테이블별 XML은 일반 DAO namespace로 연결한다.
Lab용 SQL 원본은 `mybatis/mapper/lab/`에 보존하고 Lab DAO namespace로 연결한다.
두 XML 묶음은 `mybatis_config.xml`에서 각각 한 번 등록한다. 일반 XML은 `public`, Lab XML은
`clone_lab`을 참조한다. 공용 MemberDao의 시퀀스 조회는 서비스가 고정 스키마 인자를 전달한다.
기존 Map 기반 조회도 이번 작업에서 엔티티로 바꾸지 않는다.
일반 서비스의 DAO 주입도 일반 패키지로 연결했다.

일반 `prompt.Prompts`에는 기존 고정 프롬프트를 본문 변경 없이 복사했다.
일반 `support`에는 `Catalog`, `Validation`, `MessageWriter`, `AnswerEvidence`, `Pipeline`을
복사했다. 일반 분석 설정과 `AiSchemas`, `CloneTools`는 일반 `Catalog`·`Validation`을 참조한다.
`Validation`과 `MessageWriter`는 `!clone-lab` 프로필에서 활성화한다.
`Pipeline`은 일반 서비스로 연결했으며 `migration-test` 프로필에서만 빈으로 등록한다.

일반 업무 서비스는 `OwnerConversationService`, `CloneConversationService`, `AnalysisService`,
`ProfileService`, `ContextService`, `MemoryService`다. 기존 회원가입·로그인 `MemberService`는
유지하고 대화용 회원 조회·잠금은 `MemberDataService`가 담당한다.
`QueryResponse`, `ApiResponse`와 실험 요청·응답 DTO도 일반 `dto`로 복사했다.

### 테스트 전용 코드 보존

`RunService`, `ExperimentService`, `Pipeline`은 테스트 코드라는 주석을 달고
`!clone-lab & migration-test` 프로필에서만 활성화한다. 합성 인물 생성과
10쌍 대화 생성 메소드도 테스트용임을 표시했다. 일반 실행에서는 테스트 경로가 등록되지 않는다.
테스트 프로필을 명시해도 시작 시 자동 실행·유료 모델 호출·DB 초기화·실행 복구를 하지 않는다.
일반 패키지에 중복 복사했던 `Test*Controller` 8개는 제거했다. 테스트 API와 화면은 기존
`lab/controller`의 `clone-lab` 프로필에서만 제공한다. `migration-test`는 보존된 내부 테스트
서비스를 활성화할 뿐 `/api/lab` 또는 `/lab` 경로를 등록하지 않는다.

현재 일반 API의 접근·초대 구현, 대화 생성 등 기존 null 골격 메소드, 클론 ID 해석과 과거
정보이용자 세션 조회 제한은 별도 구현 대상이다. DTO·서비스 이관이 이 기능들을 새로 구현하지는 않는다.
2026-11-30 공유 DB `192.168.5.17:5432/postgres`에 24개 테이블을 적용한 뒤 `public`으로 통합했다.
`backend/design/everme.sql`은 public 기준 최초 생성용이고, 기존 혼합 스키마의 데이터 유지 이관은
`backend/design/migrate-public-schema.sql`로 수행한다. Lab 전용 DB는 이관 대상이 아니다.

```text
backend/clone-lab/
├─ README.md   # 실행 방법과 문서 진입점
├─ db/        # DBML·검토용 SQL·다이어그램 설정
├─ docs/      # API·요소 명세·검증·아키텍처 문서
├─ tools/     # 카탈로그 생성·평가·화면 검증 도구
└─ start.ps1  # 실행 스크립트
```

개발 자료 폴더와 실행 리소스 폴더를 구분한다. DB 설계는 `backend/clone-lab/db/clone-lab-design.dbml`, 실행 시 초기화 SQL은 `backend/src/main/resources/clone-lab/schema.sql`에서 관리한다.
