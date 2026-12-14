# EVERME DB 덤프 복원 방법

`.dump` 파일을 `pg_restore`로 PostgreSQL의 빈 DB에 복원하는 방법이다. 아래 명령은 프로젝트 루트 `C:\gen-ai-course\projects\EVERME`의 PowerShell에서 실행한다.

## 1. 준비

- 대상 PostgreSQL 서버를 실행한다. 백업 원본과 같은 버전 또는 호환되는 상위 버전을 사용한다.
- 대상 서버에 `pgvector` 확장 파일을 설치한다. 백업에 벡터 데이터와 확장 정의가 포함되므로 서버에 확장 파일이 필요하다.
- pgAdmin에서 새 DB를 만든다. 아래 예시의 이름은 `everme_restore`다.
- 기존 데이터가 들어 있는 DB 대신 빈 DB를 사용한다.
- 복원할 DB를 사용하는 백엔드는 중지한다.

pgAdmin에서 DB를 만드는 순서:

1. 대상 서버에 접속한다.
2. **Databases → 우클릭 → Create → Database**를 선택한다.
3. Database에 `everme_restore`, Owner에 복원에 사용할 사용자(예: `postgres`)를 입력한다.
4. Save를 누른다.

## 2. 복원 도구와 덤프 파일 확인

```powershell
cd C:\gen-ai-course\projects\EVERME

# 이 PC에서 백업할 때 준비한 도구 경로
$restoreTool = Join-Path $env:TEMP 'everme-pg-tools\pg_restore.exe'

# 위 도구가 없으면 pgAdmin에 포함된 도구를 사용한다.
if (-not (Test-Path -LiteralPath $restoreTool)) {
    $restoreTool = 'C:\Users\KOSA\AppData\Local\Programs\pgAdmin 4\runtime\pg_restore.exe'
}

if (-not (Test-Path -LiteralPath $restoreTool)) {
    throw 'pg_restore.exe 경로를 확인하세요. PostgreSQL의 bin 또는 pgAdmin의 runtime 폴더에 있습니다.'
}

# 전체 DB 백업 파일
$dumpFile = '.\backend\db\dump\everme_postgres_20261214_091955.dump'

if (-not (Test-Path -LiteralPath $dumpFile)) {
    throw '덤프 파일 경로를 확인하세요.'
}

& $restoreTool --version
& $restoreTool --list $dumpFile
```

다른 PC라면 `$restoreTool`과 `$dumpFile`을 해당 PC의 실제 경로로 바꾼다. `--list`가 정상 출력되면 백업 목록을 읽을 수 있다는 뜻이며, 실제 복원 성공 여부는 다음 단계에서 확인한다.

`unused-tables-before-drop-*.dump`는 삭제한 두 테이블만 들어 있는 별도 백업이다. 전체 DB 복원에는 사용하지 않는다. 이후 새로 만든 전체 백업이 있다면 `$dumpFile`을 그 파일로 변경한다.

## 3. 빈 DB에 복원

위 PowerShell 창에서 이어서 실행한다. 호스트·포트·사용자·DB 이름을 대상 환경에 맞춘다.

```powershell
$targetHost = 'localhost'
$targetPort = 5432
$targetUser = 'postgres'
$targetDatabase = 'everme_restore'

# 입력한 비밀번호가 화면과 명령 기록에 그대로 남지 않도록 입력받는다.
$credential = Get-Credential -UserName $targetUser -Message '복원 대상 PostgreSQL 비밀번호 입력'
$previousPgPassword = $env:PGPASSWORD

try {
    $env:PGPASSWORD = $credential.GetNetworkCredential().Password

    & $restoreTool `
        --host $targetHost `
        --port $targetPort `
        --username $targetUser `
        --dbname $targetDatabase `
        --no-password `
        --no-owner `
        --no-acl `
        --exit-on-error `
        --single-transaction `
        --verbose `
        $dumpFile

    if ($LASTEXITCODE -ne 0) {
        throw '복원에 실패했습니다. 출력된 오류를 확인하세요.'
    }

    Write-Host 'DB 복원이 완료되었습니다.'
} finally {
    $env:PGPASSWORD = $previousPgPassword
}
```

PowerShell의 줄 끝 백틱(`` ` ``) 뒤에는 공백을 넣지 않는다.

옵션의 의미:

| 옵션 | 의미 |
| --- | --- |
| `--no-owner` | 원본 DB의 소유자 계정으로 변경하지 않음 |
| `--no-acl` | 원본 DB의 GRANT·REVOKE 권한 설정을 복원하지 않음 |
| `--exit-on-error` | 오류가 발생하면 중단 |
| `--single-transaction` | 복원 전체를 하나의 트랜잭션으로 처리하고 실패 시 롤백 |
| `--verbose` | 진행 상황 출력 |

별도 앱 접속 계정을 사용한다면 복원 후 필요한 DB 권한을 설정한다. 위 명령은 원본 DB를 삭제하거나 덮어쓰지 않으며, 지정한 대상 DB에 객체와 데이터를 만든다.

## 4. 복원 결과 확인

pgAdmin에서 `everme_restore`의 Query Tool을 열고 실행한다.

```sql
SELECT current_database(), version();

SELECT extname, extversion
FROM pg_extension
WHERE extname = 'vector';

SELECT 'member' AS table_name, count(*) AS row_count FROM public.member
UNION ALL
SELECT 'sessions', count(*) FROM public.sessions
UNION ALL
SELECT 'session_messages', count(*) FROM public.session_messages;
```

대상 DB 이름과 테이블·데이터·vector 확장을 확인한다. 필요하면 백업 시점의 행 수와 비교한다. 앱을 연결한 뒤 로그인·대화 이력·클론 대시보드도 확인한다.

## 5. 백엔드 연결 변경

`backend/src/main/resources/application.properties`의 데이터소스 설정을 복원 대상에 맞춘다.

```properties
spring.datasource.url=jdbc:postgresql://localhost:5432/everme_restore
spring.datasource.username=postgres
spring.datasource.password=대상DB비밀번호
```

비밀번호를 Git에 커밋하지 않는다. 파일을 바꾸는 대신 환경 변수로 지정해 실행할 수도 있다.

```powershell
$env:SPRING_DATASOURCE_URL = 'jdbc:postgresql://localhost:5432/everme_restore'
$env:SPRING_DATASOURCE_USERNAME = 'postgres'
$credential = Get-Credential -UserName postgres -Message '백엔드 DB 비밀번호 입력'
$env:SPRING_DATASOURCE_PASSWORD = $credential.GetNetworkCredential().Password

cd .\backend
.\gradlew.bat bootRun
```

환경 변수는 해당 PowerShell에서 실행하는 백엔드에 적용된다. 복원 데이터에 미처리 색인 등이 있으면 백엔드 설정에 따라 후속 작업이 실행될 수 있으므로 실행 전 관련 설정을 확인한다.

## 6. 자주 발생하는 오류

| 오류 | 확인·조치 |
| --- | --- |
| `connection refused` | PostgreSQL 실행 상태, 호스트, 포트 확인 |
| `password authentication failed` | 대상 서버의 사용자·비밀번호 확인 |
| `database ... does not exist` | pgAdmin에서 대상 DB를 먼저 생성 |
| `relation ... already exists` | 대상이 빈 DB인지 확인하고 새 빈 DB로 복원 |
| `extension "vector" is not available` | 대상 PostgreSQL 서버에 pgvector 확장 파일 설치 |
| `unsupported version ... in file header` | 백업 형식을 지원하는 더 최신 `pg_restore` 사용 |
| `permission denied` | 확장·스키마·테이블 생성 권한이 있는 사용자로 복원 |

## 백업 시점 관련 사항

- `everme_postgres_20261214_091955.dump`는 `conversation_starters`, `clone_validation_cases` 삭제 전 백업이다. 이 파일을 복원하면 두 테이블도 다시 생긴다.
- 덤프에는 백업 시점의 DB 구조·데이터가 들어 있다. 이후 변경 사항은 포함되지 않는다.
- PostgreSQL 서버 전체의 역할·비밀번호, 서버 설정, DB 밖 업로드 파일은 이 덤프로 복원되지 않는다.
- 이 문서는 복원 절차 안내이며 실제 복원 명령은 실행하지 않았다.
