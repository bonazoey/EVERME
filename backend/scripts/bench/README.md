# AI 대변인 답변 시간 측정

같은 질문 10개를 정보이용자로 보내 답변 시간을 재고, 서버 로그로 구간(모델 왕복·신뢰도 판정·검색·임베딩·제목)별 시간을 집계한다.

화면과 같은 스트림 API(`/messages/stream`)로 보내 세 시점을 잰다.

| 시점 | 뜻 |
| --- | --- |
| 첫 초안 | 화면에 검증 전 답변 글자가 처음 뜨는 시간(`draft` 이벤트) |
| 답 확정 | 검증·저장된 답변이 오는 시간(`done` 이벤트) |
| 판정 완료 | 근거 패널의 신뢰도 판정이 채워지는 시간(`reliability` 이벤트, 판정을 답 뒤로 뺀 버전부터). 그 전 버전은 답 확정과 같다 |

다음 질문은 판정까지 끝난 뒤 보낸다.

## 파일

| 파일 | 하는 일 |
| --- | --- |
| `bench.mjs` | 한 회차 측정: 새 대화를 만들고 질문 10개를 보내 `results/result-<회차>.json`에 저장 |
| `run-rounds.ps1` | 여러 회차 자동 반복: 회차마다 `<버전>.jar`를 8081로 새로 띄우고 측정한 뒤 끈다 |
| `agg.mjs` | 한 회차의 서버 로그로 구간별 시간 집계 |
| `pool.mjs` | 두 버전의 여러 회차를 합쳐 중앙값·p90·품질 비교 |
| `reads.mjs` | 원문 읽기(readConversation)가 왜 남았는지 분류 |
| `usage.mjs` | 서버 로그로 모델 호출 수·토큰 합산(비용 추정) |
| `stats.mjs` | 중앙값·p90 계산 |

## 순서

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
- 6회차에 약 25분 걸린다. 중간에 멈추면 남은 회차만 `-Order`에 다시 넣는다. 회차 안에서 멈췄으면 `$env:BENCH_FROM="4"`(5번째 질문부터)처럼 이어서 보낼 수 있지만, 그 회차는 다시 재는 편이 깔끔하다.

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

## 주의

- 비용: 1회차(질문 10개)에 모델·임베딩 호출 약 85~100회, 약 0.13~0.15달러(추정). 번갈아 3회씩이면 약 0.9달러.
- 측정마다 팀 DB에 정보이용자 대화가 하나씩 남는다.
- 계정은 환경변수로만 넘기고 파일·커밋에 적지 않는다.
- `results/`, `*.log`, `*.out`, `*.err`, `*.jar`는 클론 답변·계정 이메일이 들어 있거나 용량이 커서 커밋하지 않는다(`.gitignore`).
