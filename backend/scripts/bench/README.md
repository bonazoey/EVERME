# AI 대변인 답변 시간 측정

같은 질문 10개를 정보이용자로 보내 답변 시간을 재고, 서버 로그로 구간(모델 왕복·신뢰도 판정·검색·임베딩·제목)별 시간을 집계한다.

화면과 같은 스트림 API(`/messages/stream`)로 보내 세 시점을 잰다.

| 시점 | 뜻 |
| --- | --- |
| 첫 초안 | 화면에 검증 전 답변 글자가 처음 뜨는 시간(`draft` 이벤트) |
| 답 확정 | 검증·저장된 답변이 오는 시간(`done` 이벤트) |
| 판정 완료 | 근거 패널의 신뢰도 판정이 채워지는 시간(`reliability` 이벤트, 판정을 답 뒤로 뺀 버전부터). 그 전 버전은 답 확정과 같다 |

다음 질문은 판정까지 끝난 뒤 보낸다.

## 순서

```powershell
# 1. 측정할 버전을 jar로 고정 (EVERME/backend에서)
.\gradlew.bat clean build
copy build\libs\backend-0.0.1-SNAPSHOT.jar scripts\bench\before.jar

# 2. 평소 서버(8080)와 따로 8081로 실행, 로그는 파일로
cd scripts\bench
java -jar before.jar --server.port=8081 --knowledge.index.enabled=false --logging.file.name=before.log

# 3. 다른 터미널에서 측정 (계정은 환경변수로만 넘긴다)
$env:EV_EMAIL="<정보이용자 계정>"; $env:EV_PW="<비밀번호>"
node bench.mjs before-1 <클론 소유자 이메일>

# 4. 집계
node agg.mjs before.log results\result-before-1.json
```

- 버전마다 서버를 새로 켜고 새 로그 파일을 쓴다. 한 로그에 여러 회차가 있으면 함께 집계된다.
- 전 → 후 → 전 → 후로 번갈아 3회 이상 재고 중앙값과 p90을 비교한다.
- `BENCH_LIMIT=1`이면 질문 1개만 보내 빠르게 점검한다.
- 측정마다 팀 DB에 정보이용자 대화가 하나씩 남는다.
- `results/`, `*.log`, `*.jar`는 클론 답변·계정 이메일이 들어 있거나 용량이 커서 커밋하지 않는다(`.gitignore`).
