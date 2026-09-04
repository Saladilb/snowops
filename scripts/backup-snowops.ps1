param(
  [string]$BackupDir = $(if ($env:BACKUP_DIR) { $env:BACKUP_DIR } else { './backups' }),
  [string]$ComposeFile = 'docker-compose.prod.yml',
  [string]$EnvFile = $(if ($env:ENV_FILE) { $env:ENV_FILE } else { '.env.prod' }),
  [string]$DbService = 'db',
  [string]$BackendService = 'backend',
  [string]$DbName = $(if ($env:POSTGRES_DB) { $env:POSTGRES_DB } else { 'snowops' }),
  [string]$DbUser = $(if ($env:POSTGRES_USER) { $env:POSTGRES_USER } else { 'snowops' }),
  [int]$RetentionDays = $(if ($env:BACKUP_RETENTION_DAYS) { [int]$env:BACKUP_RETENTION_DAYS } else { 14 })
)
$ErrorActionPreference = 'Stop'
$composePrefix = @('compose')
if (Test-Path $EnvFile) { $composePrefix += @('--env-file', $EnvFile) }
$composePrefix += @('-f', $ComposeFile)
function Invoke-Compose([string[]]$Arguments) {
  & docker @composePrefix @Arguments
  if ($LASTEXITCODE -ne 0) { throw "docker compose failed: $($Arguments -join ' ')" }
}
$stamp = (Get-Date).ToUniversalTime().ToString('yyyyMMddTHHmmssZ')
$bundle = Join-Path $BackupDir "snowops-$stamp"
$tmp = "$bundle.tmp"
New-Item -ItemType Directory -Force -Path $BackupDir | Out-Null
if (Test-Path $bundle) { throw "Backup bundle already exists: $bundle" }
Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $tmp | Out-Null
function Invoke-BinaryCapture([string[]]$Arguments, [string]$Output) {
  $process = Start-Process -FilePath 'docker' -ArgumentList ($composePrefix + $Arguments) -NoNewWindow -Wait -PassThru -RedirectStandardOutput $Output
  if ($process.ExitCode -ne 0) { throw "docker failed with exit code $($process.ExitCode)" }
}
$backendStopped = $false
try {
  $mediaBackend = (& docker @composePrefix exec -T $BackendService sh -c 'printf %s "${SNOWOPS_MEDIA_STORAGE_BACKEND:-LOCAL}"').Trim()
  if ($LASTEXITCODE -ne 0) { throw 'Could not determine media storage backend' }
  $mediaPath = (& docker @composePrefix exec -T $BackendService sh -c 'printf %s "${SNOWOPS_MEDIA_STORAGE_PATH:-/var/lib/snowops/media}"').Trim()
  if ($LASTEXITCODE -ne 0 -or -not $mediaPath.StartsWith('/')) { throw 'Could not determine media storage path' }
  if ($mediaBackend -ne 'LOCAL') { throw "Media backend is $mediaBackend. Configure and verify an external object-storage backup first." }

  Invoke-Compose -Arguments @('stop', $BackendService)
  $backendStopped = $true
  $DbName = (& docker @composePrefix exec -T $DbService sh -c 'printf %s "${POSTGRES_DB:-snowops}"').Trim()
  $DbUser = (& docker @composePrefix exec -T $DbService sh -c 'printf %s "${POSTGRES_USER:-snowops}"').Trim()
  if ($LASTEXITCODE -ne 0 -or -not $DbName -or -not $DbUser) { throw 'Could not determine PostgreSQL database identity' }
  Invoke-BinaryCapture -Arguments @('exec','-T',$DbService,'pg_dump','-U',$DbUser,'-d',$DbName,'-Fc') -Output (Join-Path $tmp 'database.dump')
  Invoke-BinaryCapture -Arguments @('run','--rm','--no-deps','-T','--entrypoint','sh',$BackendService,'-c','cd "$1" && tar -czf - .','sh',$mediaPath) -Output (Join-Path $tmp 'media.tar.gz')
  if ((Get-Item (Join-Path $tmp 'database.dump')).Length -eq 0) { throw 'Empty database dump' }
  if ((Get-Item (Join-Path $tmp 'media.tar.gz')).Length -eq 0) { throw 'Empty media archive' }

  Invoke-Compose -Arguments @('start', $BackendService) | Out-Null
  $backendStopped = $false
  Invoke-Compose -Arguments @('up','-d','--wait','--wait-timeout','180',$BackendService) | Out-Null

  @("SNOWOPS_BACKUP_FORMAT=1","CREATED_AT_UTC=$stamp","DATABASE_NAME=$DbName","DATABASE_SERVICE=$DbService","MEDIA_SERVICE=$BackendService","MEDIA_PATH=$mediaPath","MEDIA_BACKEND=$mediaBackend","CONSISTENCY_MODE=BACKEND_STOPPED") | Set-Content -Encoding utf8 (Join-Path $tmp 'manifest.env')
  $lines = foreach ($name in @('database.dump','media.tar.gz','manifest.env')) { $hash=(Get-FileHash -Algorithm SHA256 (Join-Path $tmp $name)).Hash.ToLowerInvariant(); "$hash  $name" }
  $lines | Set-Content -Encoding ascii (Join-Path $tmp 'SHA256SUMS')
  & "$PSScriptRoot/verify-backup.ps1" -Bundle $tmp -ComposeFile $ComposeFile -EnvFile $EnvFile -DbService $DbService -BackendService $BackendService
  Move-Item $tmp $bundle
  if ($RetentionDays -gt 0) { Get-ChildItem $BackupDir -Directory -Filter 'snowops-*' | Where-Object LastWriteTimeUtc -lt (Get-Date).ToUniversalTime().AddDays(-$RetentionDays) | Remove-Item -Recurse -Force }
  Write-Host "Backup bundle written: $bundle"
} finally {
  if ($backendStopped) { try { Invoke-Compose -Arguments @('start', $BackendService) | Out-Null } catch { Write-Warning $_ } }
  Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
}
