param([Parameter(Mandatory=$true)][string]$Bundle)
$ErrorActionPreference = 'Stop'
throw @"
The legacy PowerShell restore path is disabled because it cannot guarantee an atomic database + media cutover.
Run the verified production restore from Linux (or a Linux deployment host):
  CONFIRM_RESTORE=RESTORE ./scripts/restore-snowops.sh '$Bundle'
"@
