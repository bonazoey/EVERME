<div align="center">

<img src="../../../frontend/public/everme_logo.svg" width="96" alt="EVERME 로고" />

# EVERME · 대변인 응답 성능 측정

**나를 이어가는 대화**

<img alt="PostgreSQL" src="https://img.shields.io/badge/PostgreSQL-4169E1?style=flat-square&logo=postgresql&logoColor=white" />
<img alt="수동 성능 측정" src="https://img.shields.io/badge/%EC%88%98%EB%8F%99%20%EC%84%B1%EB%8A%A5%20%EC%B8%A1%EC%A0%95-4C7059?style=flat-square" />

[프로젝트 소개](../../../README.md) · [Back-end](../../README.md)

</div>

## ⚙️ 기술 스택

Node.js 스크립트 · PowerShell · Java 실행 JAR · SSE API · 서버 로그. 실제 DB·외부 AI를 사용하는 수동 측정 도구입니다.

## 📝 소개

같은 질문 10개를 정보이용자로 보내 답변 시간을 재고, 서버 로그로 구간(모델 왕복·신뢰도 판정·검색·임베딩·제목)별 시간을 집계한다.

화면과 같은 스트림 API(`/messages/stream`)로 보내 세 시점을 잰다.

| 시점 | 뜻 |
| --- | --- |
| 첫 초안 | 화면에 검증 전 답변 글자가 처음 뜨는 시간(`draft` 이벤트) |
| 답 확정 | 검증·저장된 답변이 오는 시간(`done` 이벤트) |
| 판정 완료 | 근거 패널의 신뢰도 판정이 채워지는 시간(`reliability` 이벤트, 판정을 답 뒤로 뺀 버전부터). 그 전 버전은 답 확정과 같다 |

다음 질문은 판정까지 끝난 뒤 보낸다.

## 📂 도구 구성

| 파일 | 하는 일 |
| --- | --- |
| `bench.mjs` | 한 회차 측정: 새 대화를 만들고 질문 10개를 보내 `results/result-<회차>.json`에 저장 |
| `run-rounds.ps1` | 여러 회차 자동 반복: 회차마다 `<버전>.jar`를 8081로 새로 띄우고 측정한 뒤 끈다 |
| `agg.mjs` | 한 회차의 서버 로그로 구간별 시간 집계 |
| `pool.mjs` | 두 버전의 여러 회차를 합쳐 중앙값·p90·품질 비교 |
| `reads.mjs` | 원문 읽기(readConversation)가 왜 남았는지 분류 |
| `usage.mjs` | 서버 로그로 모델 호출 수·토큰 합산(비용 추정) |
| `stats.mjs` | 중앙값·p90 계산 |

## 🚀 실행 방법

아래 명령은 모두 `EVERME/backend/scripts/bench`에서 실행한다(1번 제외). 평소 서버(8080)는 그대로 두고 측정용 서버는 8081로 띄운다.

### 1. 비교할 두 버전을 jar로 고정

jar 이름의 `-` 앞부분이 버전 이름이 된다(`fixonly.jar` → 회차 `fixonly-1`, `fixonly-2` …).

```powershell
# 지금 브랜치 (EVERME/backend에서)
.\gradlew.bat clean build
copy build\libs\backend-0.0.1-SNAPSHOT.jar scripts\bench\merged.jar

# 다른 브랜치·커밋: 작업 폴더를 건드리지 않게 worktree로 꺼내 빌드 (EVERME에서)
git fetch
git worktree add ..\wt-compare origin/fix/chat-result
cd ..\wt-compare\backend
.\gradlew.bat bootJar
copy build\libs\backend-0.0.1-SNAPSHOT.jar ..\..\EVERME\backend\scripts\bench\fixonly.jar
cd ..\..\EVERME
git worktree remove ..\wt-compare
```

### 2. 연결 점검 (질문 1개)

```powershell
$env:EV_EMAIL="<정보이용자 이메일>"; $env:EV_PW="<비밀번호>"
$env:BENCH_LIMIT="1"
.\run-rounds.ps1 -Owner <클론 소유자 이메일> -Order fixonly-0
Remove-Item Env:BENCH_LIMIT
```

`성공 1/1`이 나오면 계정·서버·대화 생성이 모두 된다. 실패하면 `fixonly-0.err`, `fixonly-0.log`를 본다.

### 3. 번갈아 3회씩 측정

```powershell
.\run-rounds.ps1 -Owner <클론 소유자 이메일> -Order fixonly-1,merged-1,fixonly-2,merged-2,fixonly-3,merged-3
```

- 회차마다 서버를 새로 켜고 새 로그(`<회차>.log`)를 쓴다. 한 로그에 두 회차가 섞이면 집계가 틀어진다.
- 번갈아 재는 이유: 모델 제공사의 시간대별 속도 차이가 한 버전에만 몰리지 않게 한다.
- 실행 시간은 데이터·모델·네트워크·재시도에 따라 달라진다. 중간에 멈추면 남은 회차만 `-Order`에 다시 넣는다. 회차 안에서 멈췄으면 `$env:BENCH_FROM="4"`(5번째 질문부터)처럼 이어서 보낼 수 있지만, 그 회차는 다시 재는 편이 깔끔하다.

수동으로 한 회차씩 재려면 터미널 두 개를 쓴다.

```powershell
# 터미널 A: 서버
java -jar fixonly.jar --server.port=8081 --knowledge.index.enabled=false --logging.file.name=fixonly-1.log
# 터미널 B: 측정 (서버가 뜬 뒤). 끝나면 A에서 Ctrl+C
node bench.mjs fixonly-1 <클론 소유자 이메일>
```

`--knowledge.index.enabled=false`는 뒤에서 도는 색인 작업이 측정 시간에 섞이지 않게 끈다.

### 4. 집계

```powershell
node pool.mjs fixonly:1,2,3 merged:1,2,3          # 두 버전 비교 (앞이 기준)
node agg.mjs fixonly-1.log results\result-fixonly-1.json   # 회차별 구간 시간
node reads.mjs fixonly:1,2,3 merged:1,2,3         # 원문 읽기가 남은 이유
node usage.mjs fixonly-1.log merged-1.log         # 호출 수·토큰
```

### 5. 결과 읽는 법

| 볼 것 | 어디서 | 판단 |
| --- | --- | --- |
| 첫 초안·답 확정·판정 완료의 중앙값·p90 | `pool.mjs` | 중앙값 차이가 1초 미만이면 잡음으로 본다 |
| 성공 수 · 못 찾음 수 | `pool.mjs` | 빨라져도 못 찾음이 늘면 개선이 아니다 |
| claim 평균 · 신뢰도 점수 평균 | `pool.mjs` | 답 품질이 유지되는지 |
| 모델 왕복 수 · 도구 · 입력 토큰 | `agg.mjs` | 속도 차이가 어디서 났는지 |

- 한 회차가 크게 튀면(모델 제공사 지연 등) 그 회차를 빼고 한 번 더 `pool.mjs`를 돌려, 넣었을 때와 결론이 같은지 본다.
- 속도 숫자는 어느 커밋 기준인지 함께 기록한다. 검색 방식이 바뀌는 변경이 들어오면 이전 숫자는 기준선이 아니다.

## ⚠️ 실행 시 확인

- 실제 모델·임베딩 비용이 발생한다. 과거 고정 달러 추정치를 현재 비용으로 사용하지 않고 실행 모델·usage·공급자 요금으로 별도 산정한다.
- 측정마다 팀 DB에 정보이용자 대화가 하나씩 남는다.
- 계정은 환경변수로만 넘기고 파일·커밋에 적지 않는다.
- `results/`, `*.log`, `*.out`, `*.err`, `*.jar`는 클론 답변·계정 이메일이 들어 있거나 용량이 커서 커밋하지 않는다(`.gitignore`).

## 🤔 기술적 비교 기준

- 브랜치명·jar명은 비교 예시다. 실행 전 실제 커밋과 빌드 설정을 확인한다.
- bench.mjs는 POST /api/viewer와 /api/viewer/{conversationId}/messages/stream을 사용한다. 과거 버전의 이벤트 순서·응답 필드가 다를 수 있다.
- 기본 질문은 시연 데이터에 맞춰져 있다. BENCH_QUESTIONS에 |로 구분한 질문을 지정하고 BENCH_LIMIT·BENCH_FROM으로 범위를 정할 수 있다.
- 초안은 저장·검증된 최종 답변이 아니다. done·reliability 시점과 근거 품질을 함께 비교한다.
- 실제 DB에 대화를 저장하고 유료 AI를 호출한다. 일반 단위 테스트나 문서 검증에서 자동 실행하지 않는다.

---

[README 구성 템플릿](https://github.com/yewon-Noh/readme-template)을 EVERME의 구현과 문서 용도에 맞게 적용했습니다.
