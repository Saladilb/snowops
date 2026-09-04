param([Parameter(Mandatory=$true)][string]$Bundle,[string]$ComposeFile='docker-compose.prod.yml',[string]$EnvFile=$(if($env:ENV_FILE){$env:ENV_FILE}else{'.env.prod'}),[string]$DbService='db',[string]$BackendService='backend')
$ErrorActionPreference='Stop'
$composePrefix=@('compose')
if(Test-Path $EnvFile){$composePrefix+=@('--env-file',$EnvFile)}
$composePrefix+=@('-f',$ComposeFile)
$expected=@{}
Get-Content (Join-Path $Bundle 'SHA256SUMS') | ForEach-Object { if ($_ -match '^([0-9a-fA-F]{64})  (.+)$') { $expected[$Matches[2]]=$Matches[1].ToLowerInvariant() } }
foreach($name in @('database.dump','media.tar.gz','manifest.env')) { $path=Join-Path $Bundle $name; if(-not(Test-Path $path)){throw "Missing backup member: $name"}; $actual=(Get-FileHash -Algorithm SHA256 $path).Hash.ToLowerInvariant(); if($expected[$name] -ne $actual){throw "Checksum mismatch: $name"} }
Get-Content -Raw -AsByteStream (Join-Path $Bundle 'database.dump') | docker @composePrefix exec -T $DbService pg_restore --list | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'pg_restore could not read database.dump' }
Get-Content -Raw -AsByteStream (Join-Path $Bundle 'media.tar.gz') | docker @composePrefix run --rm --no-deps -T --entrypoint sh $BackendService -c 'tar -tzf - >/dev/null'
if ($LASTEXITCODE -ne 0) { throw 'tar could not read media.tar.gz' }
Write-Host "Backup verified: $Bundle"
