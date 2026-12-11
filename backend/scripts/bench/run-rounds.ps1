# 버전별 jar를 번갈아 8081로 띄워 bench.mjs를 돌린다(bench 폴더의 <버전>.jar를 쓴다).
# 사용(bench 폴더에서):
#   $env:EV_EMAIL="<정보이용자 이메일>"; $env:EV_PW="<비밀번호>"
#   .\run-rounds.ps1 -Owner <클론 소유자 이메일> -Order fixonly-1,merged-1,fixonly-2,merged-2,fixonly-3,merged-3
# 회차마다 서버를 새로 켜고 <회차>.log에 로그를 남긴 뒤 끈다. 계정은 환경변수로만 넘기고 출력하지 않는다.
param(
  [Parameter(Mandatory = $true)][string]$Owner,
  [Parameter(Mandatory = $true)][string[]]$Order,
  [int]$Port = 8081
)
$ErrorActionPreference = "Stop"
$dir = $PSScriptRoot
if (-not $env:EV_EMAIL -or -not $env:EV_PW) { throw "EV_EMAIL, EV_PW 환경변수가 필요합니다." }
if (Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue) { throw "$Port 포트가 이미 쓰이고 있습니다. 측정용 서버를 먼저 끄세요." }
foreach ($label in $Order) {
  $jar = Join-Path $dir (($label -split "-")[0] + ".jar")
  if (-not (Test-Path $jar)) { throw "jar가 없습니다: $jar" }
  $log = Join-Path $dir "$label.log"
  if (Test-Path $log) { Remove-Item $log }
  $p = Start-Process -FilePath "java" -ArgumentList "-Dstdout.encoding=UTF-8", "-jar", $jar, "--server.port=$Port", "--knowledge.index.enabled=false", "--logging.file.name=$log" -PassThru -WindowStyle Hidden -RedirectStandardOutput (Join-Path $dir "$label.out") -RedirectStandardError (Join-Path $dir "$label.err")
  $up = $false
  for ($i = 0; $i -lt 90; $i++) {
    Start-Sleep -Seconds 1
    if (Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue) { $up = $true; break }
  }
  if (-not $up) { Stop-Process -Id $p.Id -Force; throw "서버가 뜨지 않았습니다: $label ($label.err 확인)" }
  Write-Output "=== $label (pid $($p.Id))"
  Push-Location $dir
  try { node bench.mjs $label $Owner "http://localhost:$Port" 2>&1 | Write-Output } finally { Pop-Location }
  Stop-Process -Id $p.Id -Force
  Start-Sleep -Seconds 3
}
Write-Output "ALL DONE"
