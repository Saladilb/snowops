@echo off
setlocal
set "BASE_DIR=%~dp0"
set "PROPERTIES=%BASE_DIR%.mvn\wrapper\maven-wrapper.properties"
if not exist "%PROPERTIES%" (
  echo Missing %PROPERTIES% 1>&2
  exit /b 1
)
for /f "tokens=1,* delims==" %%A in (%PROPERTIES%) do (
  if "%%A"=="distributionUrl" set "DISTRIBUTION_URL=%%B"
  if "%%A"=="distributionSha256Sum" set "DISTRIBUTION_SHA256=%%B"
)
if not defined DISTRIBUTION_URL exit /b 1
if not defined DISTRIBUTION_SHA256 exit /b 1
if "%MAVEN_USER_HOME%"=="" set "MAVEN_USER_HOME=%USERPROFILE%\.m2"
set "MAVEN_HOME=%MAVEN_USER_HOME%\wrapper\dists\apache-maven-3.9.11\snowops-pinned\apache-maven-3.9.11"
if not exist "%MAVEN_HOME%\bin\mvn.cmd" (
  powershell -NoProfile -ExecutionPolicy Bypass -Command ^
    "$ErrorActionPreference='Stop'; $url='%DISTRIBUTION_URL%'; $expected='%DISTRIBUTION_SHA256%'.ToLowerInvariant(); $root='%MAVEN_USER_HOME%\wrapper\dists\apache-maven-3.9.11\snowops-pinned'; $archive=Join-Path $env:TEMP ('apache-maven-'+[guid]::NewGuid().ToString('N')+'.zip'); try { [Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12; Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $archive; $actual=(Get-FileHash $archive -Algorithm SHA256).Hash.ToLowerInvariant(); if($actual -ne $expected){throw 'Maven distribution SHA-256 mismatch'}; $stage=$root+'.tmp-'+[guid]::NewGuid().ToString('N'); New-Item -ItemType Directory -Force -Path $stage ^| Out-Null; Expand-Archive -Path $archive -DestinationPath $stage; New-Item -ItemType Directory -Force -Path $root ^| Out-Null; $source=Join-Path $stage 'apache-maven-3.9.11'; $target=Join-Path $root 'apache-maven-3.9.11'; if(-not(Test-Path $target)){Move-Item $source $target}; Remove-Item $stage -Recurse -Force } finally { Remove-Item $archive -Force -ErrorAction SilentlyContinue }"
  if errorlevel 1 exit /b 1
)
call "%MAVEN_HOME%\bin\mvn.cmd" %*
exit /b %ERRORLEVEL%
