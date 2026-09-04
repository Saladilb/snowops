param(
    [string]$BaseUrl = "http://localhost:8080",
    [string]$Username = "admin",
    [string]$Password = "snowops-demo",
    [switch]$EnableMedia
)

$ErrorActionPreference = "Stop"

$loginBody = @{ username = $Username; password = $Password } | ConvertTo-Json
$login = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/auth/login" -ContentType "application/json" -Body $loginBody -SessionVariable session
Write-Host "Authenticated as $($login.username)"
$csrf = Invoke-RestMethod -Uri "$BaseUrl/api/auth/csrf" -WebSession $session
$adminHeaders = @{ "X-XSRF-TOKEN" = $csrf.token }

$settlements = Invoke-RestMethod -Uri "$BaseUrl/api/settlements" -WebSession $session
if ($settlements.Count -lt 1) { throw "No demo settlement found" }
$settlement = $settlements | Where-Object { $_.publicSlug -eq "lesnoy-bereg" } | Select-Object -First 1
if (-not $settlement) { throw "Demo settlement lesnoy-bereg not found" }
Write-Host "Settlement: $($settlement.name), roads: $($settlement.roadSegmentsCount)"

$public = Invoke-RestMethod -Uri "$BaseUrl/public/lesnoy-bereg"
if ($public.roads.Count -lt 10) { throw "Expected at least 10 demo roads" }
if ($public.history.Count -lt 1) { throw "Expected a published demo report" }
Write-Host "Public page: $($public.winterStatus), history: $($public.history.Count)"

$contractors = Invoke-RestMethod -Uri "$BaseUrl/api/settlements/$($settlement.id)/contractors" -WebSession $session
$vehicles = Invoke-RestMethod -Uri "$BaseUrl/api/settlements/$($settlement.id)/vehicles" -WebSession $session
$weather = Invoke-RestMethod -Uri "$BaseUrl/api/settlements/$($settlement.id)/weather-events" -WebSession $session
$plans = Invoke-RestMethod -Uri "$BaseUrl/api/settlements/$($settlement.id)/cleaning-plans" -WebSession $session

$createBody = @{
    settlementId = $settlement.id
    weatherEventId = $weather[0].id
    cleaningPlanId = $plans[0].id
    contractorId = $contractors[0].id
    vehicleId = $vehicles[0].id
    driverName = "Smoke test driver"
    reason = "Automated full-contour acceptance"
    sessionMode = "TEST"
    hourlyRateRub = 3000
    minBillableMinutes = 120
    plannedComment = "Automated end-to-end verification"
    publicComment = "Automated test data; no actual snow removal was performed"
    mediaCaptureEnabled = [bool]$EnableMedia
    photoIntervalSeconds = 60
    videoCaptureEnabled = [bool]$EnableMedia
    videoClipSeconds = 10
    videoIntervalSeconds = 120
} | ConvertTo-Json
$createHeaders = @{} + $adminHeaders
$createHeaders["Idempotency-Key"] = "smoke-create-$([Guid]::NewGuid().ToString('N'))"
$created = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/work-sessions" -WebSession $session -Headers $createHeaders -ContentType "application/json" -Body $createBody
$createdReplay = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/work-sessions" -WebSession $session -Headers $createHeaders -ContentType "application/json" -Body $createBody
if ($createdReplay.id -ne $created.id) { throw "Idempotent work-session replay created a different session" }
$token = ([regex]::Match($created.driverPath, 'token=([^&]+)')).Groups[1].Value
if ([string]::IsNullOrWhiteSpace($token)) { throw "Driver bootstrap token was not returned" }
$exchangeBody = @{ token = $token } | ConvertTo-Json
$exchange = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/driver/exchange" -ContentType "application/json" -Body $exchangeBody -SessionVariable driverSession
if ($exchange.session.id -ne $created.id) { throw "Driver token exchange returned another session" }

$consentBody = @{ driverName = "Smoke test driver"; accepted = $true } | ConvertTo-Json
$consented = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/driver/session/consent" -WebSession $driverSession -ContentType "application/json" -Body $consentBody
if (-not $consented.driverConsentAcceptedAt) { throw "Driver consent was not recorded" }
$started = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/driver/session/start" -WebSession $driverSession -ContentType "application/json"
if ($started.status -ne "ACTIVE") { throw "Driver session did not start" }

$gps = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/driver/session/simulate-test-route" -WebSession $driverSession
if ($gps.accepted -lt 10) { throw "Test route was not generated" }

if ($EnableMedia) {
    $testImagePath = Join-Path ([IO.Path]::GetTempPath()) "snowops-smoke-evidence.png"
    Add-Type -AssemblyName System.Drawing
    $testBitmap = New-Object System.Drawing.Bitmap 960, 540
    $testGraphics = [System.Drawing.Graphics]::FromImage($testBitmap)
    $testGraphics.Clear([System.Drawing.Color]::FromArgb(20, 44, 37))
    $testTitleFont = New-Object System.Drawing.Font "Arial", 38, ([System.Drawing.FontStyle]::Bold)
    $testBodyFont = New-Object System.Drawing.Font "Arial", 24
    $testBrush = [System.Drawing.Brushes]::White
    $testGraphics.DrawString("SNOWOPS TEST FRAME", $testTitleFont, $testBrush, 70, 180)
    $testGraphics.DrawString("NO REAL SNOW REMOVAL", $testBodyFont, $testBrush, 72, 255)
    $testBitmap.Save($testImagePath, [System.Drawing.Imaging.ImageFormat]::Png)
    $testGraphics.Dispose()
    $testTitleFont.Dispose()
    $testBodyFont.Dispose()
    $testBitmap.Dispose()
    $capturedAt = [DateTimeOffset]::UtcNow.ToString("o")
    $uploadJson = & curl.exe --fail --silent --show-error -X POST `
        -F "file=@$testImagePath;type=image/png" `
        -F "mediaType=PHOTO" `
        -F "capturedAt=$capturedAt" `
        -F "captureSource=PHONE_WEB" `
        -b ($driverSession.Cookies.GetCookieHeader($BaseUrl)) `
        "$BaseUrl/api/driver/session/evidence"
    if ($LASTEXITCODE -ne 0) { throw "Evidence upload failed" }
    $evidence = $uploadJson | ConvertFrom-Json
    if (-not $evidence.id) { throw "Evidence response has no id" }

    try {
        Invoke-WebRequest -UseBasicParsing -Uri "$BaseUrl/public/evidence/$($evidence.id)/content" | Out-Null
        throw "Pending evidence was exposed publicly"
    } catch [System.Net.WebException] {
        $statusCode = [int]$_.Exception.Response.StatusCode
        if ($statusCode -ne 404) { throw }
    }

    $duplicateJson = & curl.exe --fail --silent --show-error -X POST `
        -F "file=@$testImagePath;type=image/png" `
        -F "mediaType=PHOTO" `
        -F "capturedAt=$capturedAt" `
        -F "captureSource=PHONE_WEB" `
        -b ($driverSession.Cookies.GetCookieHeader($BaseUrl)) `
        "$BaseUrl/api/driver/session/evidence"
    if ($LASTEXITCODE -ne 0) { throw "Duplicate evidence upload failed" }
    $duplicate = $duplicateJson | ConvertFrom-Json
    if ($duplicate.id -ne $evidence.id) { throw "Evidence deduplication failed" }

    $moderationBody = @{
        status = "APPROVED"
        publicVisible = $true
        moderationNote = "Automated smoke-test frame"
    } | ConvertTo-Json
    $moderated = Invoke-RestMethod -Method Patch -Uri "$BaseUrl/api/evidence/$($evidence.id)" -WebSession $session -Headers $adminHeaders -ContentType "application/json" -Body $moderationBody
    if ($moderated.status -ne "APPROVED" -or -not $moderated.publicVisible) { throw "Evidence moderation failed" }
    try {
        Invoke-WebRequest -UseBasicParsing -Uri "$BaseUrl/public/evidence/$($evidence.id)/content" | Out-Null
        throw "Approved evidence was exposed before report publication"
    } catch [System.Net.WebException] {
        $statusCode = [int]$_.Exception.Response.StatusCode
        if ($statusCode -ne 404) { throw }
    }
    $publicDraft = Invoke-RestMethod -Uri "$BaseUrl/public/lesnoy-bereg"
    if ($publicDraft.currentSession.cost -or @($publicDraft.currentSession.evidence).Count -ne 0) {
        throw "Draft financial or evidence data was exposed publicly"
    }

} else {
    $evidence = $null
    $publicDraft = Invoke-RestMethod -Uri "$BaseUrl/public/lesnoy-bereg"
    if ($publicDraft.currentSession.cost -or @($publicDraft.currentSession.evidence).Count -ne 0) {
        throw "Draft financial or evidence data was exposed publicly"
    }
}

$completed = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/driver/session/complete" -WebSession $driverSession -ContentType "application/json" -Body (@{ comment = "Smoke test complete"; completedAt = [DateTimeOffset]::UtcNow.ToString("o") } | ConvertTo-Json)
if ($completed.status -ne "COMPLETED") { throw "Driver session did not complete" }

$details = Invoke-RestMethod -Uri "$BaseUrl/api/work-sessions/$($created.id)" -WebSession $session
if ($details.coverage.Count -lt 10) { throw "Coverage was not calculated" }
if (-not $details.cost) { throw "Cost was not calculated" }
$evidenceList = Invoke-RestMethod -Uri "$BaseUrl/api/work-sessions/$($created.id)/evidence" -WebSession $session
if ($EnableMedia -and @($evidenceList).Count -ne 1) { throw "Expected one deduplicated evidence item" }
if (-not $EnableMedia -and @($evidenceList).Count -ne 0) { throw "GPS-only smoke should not create evidence" }
$approvedRub = [long][Math]::Round($details.cost.calculatedAmountRub)
$reviewBody = @{
    adminComment = "Smoke test verified"
    publicComment = "End-to-end report"
    contractorClaimedAmountRub = $approvedRub
    approvedAmountRub = $approvedRub
    approvalStatus = "APPROVED"
    expectedVersion = $details.version
} | ConvertTo-Json
$reviewHeaders = @{} + $adminHeaders
$reviewHeaders["Idempotency-Key"] = "smoke-review-$([Guid]::NewGuid().ToString('N'))"
$reviewed = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/work-sessions/$($created.id)/review" -WebSession $session -Headers $reviewHeaders -ContentType "application/json" -Body $reviewBody
if ($reviewed.status -ne "REVIEWED") { throw "Session was not reviewed" }
$reviewReplay = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/work-sessions/$($created.id)/review" -WebSession $session -Headers $reviewHeaders -ContentType "application/json" -Body $reviewBody
if ($reviewReplay.id -ne $reviewed.id -or $reviewReplay.version -ne $reviewed.version) { throw "Idempotent review replay returned a different result" }
$staleHeaders = @{} + $adminHeaders
$staleHeaders["Idempotency-Key"] = "smoke-stale-$([Guid]::NewGuid().ToString('N'))"
try {
    $null = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/work-sessions/$($created.id)/review" -WebSession $session -Headers $staleHeaders -ContentType "application/json" -Body $reviewBody
    throw "Stale review unexpectedly succeeded"
} catch {
    $status = $_.Exception.Response.StatusCode.value__
    if ($status -ne 409) { throw }
}
$publishHeaders = @{} + $adminHeaders
$publishHeaders["Idempotency-Key"] = "smoke-publish-$([Guid]::NewGuid().ToString('N'))"
$published = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/work-sessions/$($created.id)/publish" -WebSession $session -Headers $publishHeaders -ContentType "application/json"
if ($published.status -ne "PUBLISHED") { throw "Session was not published" }
$publishReplay = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/work-sessions/$($created.id)/publish" -WebSession $session -Headers $publishHeaders -ContentType "application/json"
if ($publishReplay.id -ne $published.id -or $publishReplay.version -ne $published.version) { throw "Idempotent publication replay returned a different result" }
$publicAfterPublish = Invoke-RestMethod -Uri "$BaseUrl/public/lesnoy-bereg"
if ($publicAfterPublish.currentSession.id -ne $created.id) { throw "Published session is not visible on the public page" }
if ($EnableMedia) {
    if (@($publicAfterPublish.currentSession.evidence).Count -ne 1) { throw "Approved evidence is not listed on the public page" }
    $publicEvidence = Invoke-WebRequest -UseBasicParsing -Uri "$BaseUrl/public/evidence/$($evidence.id)/content"
    if ($publicEvidence.StatusCode -ne 200 -or $publicEvidence.Headers["Content-Type"] -notlike "image/png*") { throw "Published evidence is unavailable" }
} else {
    if (@($publicAfterPublish.currentSession.evidence).Count -ne 0) { throw "GPS-only public page should not list evidence" }
}
Write-Host "End-to-end session published with $($gps.accepted) GPS points and $($details.coverage.Count) coverage rows"
if ($EnableMedia) { Write-Host "Evidence upload, deduplication, moderation and public delivery passed for $($evidence.id)" }
Write-Host "SnowOps smoke test passed."
if ($EnableMedia) { Remove-Item -LiteralPath $testImagePath -ErrorAction SilentlyContinue }
