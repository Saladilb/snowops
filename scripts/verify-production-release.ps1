param(
    [string]$EnvFile = ".env.prod",
    [string]$ComposeFile = "docker-compose.prod.yml",
    [string]$ManifestOut = "deploy/release-manifest.json",
    [string]$SourceArchive = "",
    [switch]$Ci
)
$ErrorActionPreference = "Stop"
$argsList = @("scripts/release_manifest.py", "--env-file", $EnvFile, "--compose-file", $ComposeFile, "--output", $ManifestOut)
if ($SourceArchive) { $argsList += @("--source-archive", $SourceArchive) }
if ($Ci) { $argsList += "--allow-mutable-images" }
python @argsList
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
if (Get-Command docker -ErrorAction SilentlyContinue) {
    docker compose --env-file $EnvFile -f $ComposeFile config --quiet
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    $rendered = docker compose --env-file $EnvFile -f $ComposeFile config
    if ($rendered -match "(?m)^\s+build:") { throw "Rendered production Compose contains build" }
} else {
    Write-Warning "Docker not installed; rendered Compose validation NOT RUN"
}
