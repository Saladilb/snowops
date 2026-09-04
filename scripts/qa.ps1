param(
    [string]$BaseUrl = "http://localhost:8082",
    [string]$Username = "admin",
    [string]$Password = "snowops-demo",
    [string]$ComposeProject = "snowops"
)

$ErrorActionPreference = "Stop"
$script:Session = $null
$script:AdminHeaders = @{}
$script:DriverSession = $null
$script:SettlementId = $null
$script:Checks = 0

function Json($value) { return $value | ConvertTo-Json -Depth 30 -Compress }

$script:InvariantCulture = [System.Globalization.CultureInfo]::InvariantCulture

function Canonical-Instant([string]$Value) {
    $utc = [DateTimeOffset]::Parse($Value, $script:InvariantCulture).ToUniversalTime()
    $base = $utc.ToString("yyyy-MM-dd'T'HH:mm:ss", $script:InvariantCulture)
    $fraction = $utc.ToString("fffffff", $script:InvariantCulture)
    if ($fraction -eq "0000000") { return "$base`Z" }
    if ($fraction.Substring(3) -eq "0000") { return "$base.$($fraction.Substring(0,3))`Z" }
    if ($fraction.Substring(6) -eq "0") { return "$base.$($fraction.Substring(0,6))`Z" }
    return "$base.${fraction}00Z"
}

function Canonical-Number($Value) {
    if ($null -eq $Value) { return "" }
    return ([decimal][double]$Value).ToString("0.############################", $script:InvariantCulture)
}

function Gps-PayloadSha256($Points) {
    $pointSeparator = [char]0x001e
    $fieldSeparator = [char]0x001f
    $rows = foreach ($point in @($Points)) {
        @(
            (Canonical-Instant "$($point.recordedAt)"),
            (Canonical-Number $point.lat),
            (Canonical-Number $point.lon),
            (Canonical-Number $point.accuracyM),
            (Canonical-Number $point.speedMps),
            (Canonical-Number $point.headingDeg),
            (Canonical-Number $point.batteryLevel),
            $(if ($null -eq $point.source) { "" } else { "$($point.source)" }),
            $(if ($null -eq $point.deviceId) { "" } else { "$($point.deviceId)" }),
            $(if ($null -eq $point.sequenceNumber) { "" } else { "$($point.sequenceNumber)" }),
            $(if ($null -eq $point.signature) { "" } else { "$($point.signature)" })
        ) -join $fieldSeparator
    }
    $canonical = $rows -join $pointSeparator
    $bytes = [Text.Encoding]::UTF8.GetBytes($canonical)
    $hash = [Security.Cryptography.SHA256]::HashData($bytes)
    return ([Convert]::ToHexString($hash)).ToLowerInvariant()
}

function New-GpsBatch($Points, [string]$BatchId = "") {
    if ([string]::IsNullOrWhiteSpace($BatchId)) { $BatchId = [Guid]::NewGuid().ToString().ToLowerInvariant() }
    return @{ points = @($Points); clientBatchId = $BatchId; payloadSha256 = (Gps-PayloadSha256 @($Points)) }
}


function Request-Params([string]$Method, [string]$Path, $Body, [bool]$Admin) {
    $parameters = @{ Method = $Method; Uri = "$BaseUrl$Path"; UseBasicParsing = $true }
    if ($Admin -and $script:Session) {
        $parameters.WebSession = $script:Session
        $headers = @{}
        foreach ($name in $script:AdminHeaders.Keys) { $headers[$name] = $script:AdminHeaders[$name] }
        if ($Method -in @("POST", "PUT", "PATCH", "DELETE")) {
            $headers["Idempotency-Key"] = "qa-$([Guid]::NewGuid().ToString('N'))"
        }
        if ($headers.Count) { $parameters.Headers = $headers }
    }
    if ($null -ne $Body) {
        $parameters.ContentType = "application/json; charset=utf-8"
        $parameters.Body = [Text.Encoding]::UTF8.GetBytes((Json $Body))
    }
    return $parameters
}

function Invoke-Json([string]$Method, [string]$Path, $Body = $null, [bool]$Admin = $true) {
    $parameters = Request-Params $Method $Path $Body $Admin
    $parameters.Remove("UseBasicParsing")
    try { return Invoke-RestMethod @parameters } catch {
        $detail = $_.Exception.Message
        if ($_.ErrorDetails.Message) { $detail = $_.ErrorDetails.Message }
        throw "$Method $Path failed: $detail"
    }
}

function Assert-Status([string]$Method, [string]$Path, [int]$Expected, $Body = $null, [bool]$Admin = $true) {
    $parameters = Request-Params $Method $Path $Body $Admin
    try { $response = Invoke-WebRequest @parameters; $actual = [int]$response.StatusCode }
    catch { if ($_.Exception.Response) { $actual = [int]$_.Exception.Response.StatusCode } else { throw } }
    if ($actual -ne $Expected) { throw "$Method $Path returned $actual; expected $Expected" }
    $script:Checks++
}


function Invoke-DriverJson([string]$Method, [string]$Path, $Body = $null) {
    $parameters = @{ Method = $Method; Uri = "$BaseUrl$Path"; WebSession = $script:DriverSession }
    if ($null -ne $Body) {
        $parameters.ContentType = "application/json; charset=utf-8"
        $parameters.Body = [Text.Encoding]::UTF8.GetBytes((Json $Body))
    }
    try { return Invoke-RestMethod @parameters } catch {
        $detail = $_.Exception.Message
        if ($_.ErrorDetails.Message) { $detail = $_.ErrorDetails.Message }
        throw "$Method $Path failed: $detail"
    }
}

function Assert-DriverStatus([string]$Method, [string]$Path, [int]$Expected, $Body = $null) {
    $parameters = @{ Method = $Method; Uri = "$BaseUrl$Path"; UseBasicParsing = $true; WebSession = $script:DriverSession }
    if ($null -ne $Body) {
        $parameters.ContentType = "application/json; charset=utf-8"
        $parameters.Body = [Text.Encoding]::UTF8.GetBytes((Json $Body))
    }
    try { $response = Invoke-WebRequest @parameters; $actual = [int]$response.StatusCode }
    catch { if ($_.Exception.Response) { $actual = [int]$_.Exception.Response.StatusCode } else { throw } }
    if ($actual -ne $Expected) { throw "$Method $Path returned $actual; expected $Expected" }
    $script:Checks++
}

function Assert-True([bool]$Condition, [string]$Message) {
    if (-not $Condition) { throw $Message }
    $script:Checks++
}

function Cleanup-QaData {
    if (-not $script:SettlementId -or $script:SettlementId -notmatch '^[0-9a-f-]{36}$') { return }
    $deleteSql = "delete from settlements where id='$($script:SettlementId)'::uuid and name like '[QA]%' returning id"
    $deleted = & docker compose -p $ComposeProject exec -T database psql -U snowops -d snowops -Atc $deleteSql 2>$null
    if ("$deleted" -notmatch [regex]::Escape($script:SettlementId)) {
        Write-Warning "QA settlement was not removed automatically: $($script:SettlementId)"
    }
}

try {
    Write-Host "SnowOps GPS-only hard QA against $BaseUrl"
    Assert-Status "GET" "/api/settlements" 401 $null $false
    Assert-Status "POST" "/api/auth/login" 401 @{ username = $Username; password = "definitely-wrong" } $false

    $login = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/auth/login" -ContentType "application/json" -Body (Json @{ username = $Username; password = $Password }) -SessionVariable qaSession
    $script:Session = $qaSession
    Assert-True ($login.username -eq $Username) "Login returned an unexpected user"
    $csrf = Invoke-RestMethod -Uri "$BaseUrl/api/auth/csrf" -WebSession $script:Session
    $script:AdminHeaders = @{ "X-XSRF-TOKEN" = $csrf.token }
    Assert-True (-not [string]::IsNullOrWhiteSpace($csrf.token)) "CSRF token was not issued"

    $suffix = [Guid]::NewGuid().ToString("N").Substring(0, 10)
    $slug = "qa-$suffix"
    $settlement = Invoke-Json "POST" "/api/settlements" @{
        name = "[QA] SnowOps $suffix"; addressText = "Temporary automated QA data"; region = "Татарстан"
        cityOrDistrict = "QA"; timezone = "Europe/Moscow"; mapCenterLat = 55.7300; mapCenterLon = 48.8110
        mapZoom = 16; publicSlug = $slug; publicEnabled = $true; homesCount = 20
        gpsRetentionDays = 180; reportRetentionDays = 1095; evidenceRetentionHours = 72
    }
    $script:SettlementId = "$($settlement.id)"
    Assert-Status "POST" "/api/settlements" 409 @{
        name = "[QA] SnowOps $suffix"; addressText = "dup"; region = "Татарстан"; cityOrDistrict = "QA"; timezone = "Europe/Moscow"
        mapCenterLat = 55.7300; mapCenterLon = 48.8110; mapZoom = 16; publicSlug = $slug; publicEnabled = $true; homesCount = 20
        gpsRetentionDays = 180; reportRetentionDays = 1095; evidenceRetentionHours = 72
    }

    $roadOne = Invoke-Json "POST" "/api/settlements/$($settlement.id)/road-segments" @{
        name = "QA Main"; coordinates = @(@{ lat = 55.7300; lon = 48.8100 }, @{ lat = 55.7300; lon = 48.8120 })
        priority = "MAIN"; winterActive = $true; notes = "internal-road-note"
    }
    $roadTwo = Invoke-Json "POST" "/api/settlements/$($settlement.id)/road-segments" @{
        name = "QA Residential"; coordinates = @(@{ lat = 55.7300; lon = 48.8120 }, @{ lat = 55.7315; lon = 48.8120 })
        priority = "RESIDENTIAL"; winterActive = $true; notes = "internal-road-note-two"
    }
    Assert-Status "POST" "/api/settlements/$($settlement.id)/road-segments" 400 @{
        name = "Invalid"; coordinates = @(@{ lat = 55.73; lon = 48.81 }); priority = "MAIN"; winterActive = $true
    }

    $weatherStart = [DateTimeOffset]::UtcNow.AddHours(-2)
    $weather = Invoke-Json "POST" "/api/settlements/$($settlement.id)/weather-events" @{
        type = "MANUAL_REASON"; source = "MANUAL"; startedAt = $weatherStart.ToString("o")
        endedAt = $weatherStart.AddHours(1).ToString("o"); factText = "QA snow reason"; comment = "QA basis"
    }
    $contractor = Invoke-Json "POST" "/api/settlements/$($settlement.id)/contractors" @{
        name = "QA Contractor"; contactName = "QA"; phone = "+70000000000"; notes = "qa"; defaultHourlyRateRub = 3000; minBillableMinutes = 60
    }
    $vehicle = Invoke-Json "POST" "/api/settlements/$($settlement.id)/vehicles" @{
        contractorId = $contractor.id; name = "QA Tractor"; type = "TRACTOR"; plateNumber = "QA001"; gpsSourceType = "PHONE_WEB"; notes = "qa"
    }
    $plan = Invoke-Json "POST" "/api/settlements/$($settlement.id)/cleaning-plans" @{
        name = "QA Winter Plan"; description = "QA route"; active = $true; roadSegmentIds = @($roadOne.id, $roadTwo.id)
    }

    $work = Invoke-Json "POST" "/api/work-sessions" @{
        settlementId = $settlement.id; weatherEventId = $weather.id; cleaningPlanId = $plan.id
        contractorId = $contractor.id; vehicleId = $vehicle.id; driverName = "Sensitive QA Driver"
        reason = "QA GPS-only winter run"; sessionMode = "TEST"; hourlyRateRub = 3000; minBillableMinutes = 60
        billingMode = "HOURLY"; roundingMinutes = 15; fixedFeeRub = 0
        plannedComment = "QA planned"; publicComment = "QA public"; mediaCaptureEnabled = $false; videoCaptureEnabled = $false
    }
    $token = ([regex]::Match($work.driverPath, 'token=([^&]+)')).Groups[1].Value
    Assert-True (-not [string]::IsNullOrWhiteSpace($token)) "Driver bootstrap token was not returned"
    $exchange = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/driver/exchange" -ContentType "application/json" -Body (Json @{ token = $token }) -SessionVariable qaDriverSession
    $script:DriverSession = $qaDriverSession
    Assert-True ($exchange.session.id -eq $work.id) "Driver token exchange returned another session"
    $publicDraft = Invoke-Json "GET" "/public/$slug" $null $false
    $publicDraftJson = Json $publicDraft
    Assert-True ($null -eq $publicDraft.currentSession.cost) "Planned public session exposed draft cost"
    Assert-True ($publicDraftJson -notmatch 'internal-road-note|Sensitive QA Driver|contractorClaimedAmountRub') "Public API exposed internal data"

    Assert-DriverStatus "POST" "/api/driver/session/start" 409
    $consented = Invoke-DriverJson "POST" "/api/driver/session/consent" @{ driverName = "Sensitive QA Driver"; accepted = $true }
    Assert-True ($null -ne $consented.driverConsentAcceptedAt) "Driver consent was not recorded"
    $started = Invoke-DriverJson "POST" "/api/driver/session/start"
    Assert-True ($started.status -eq "ACTIVE") "Driver session did not start"

    $gpsBase = [DateTimeOffset]::Parse($started.startedAt).AddMilliseconds(10)
    $points = @()
    for ($index = 0; $index -lt 200; $index++) {
        $fraction = $index / 199.0
        $points += @{ recordedAt = $gpsBase.AddMilliseconds($index).ToString("o"); lat = 55.7300; lon = 48.8100 + (0.0020 * $fraction); accuracyM = 6; speedMps = 2.5; source = "BROWSER" }
    }
    $tooMany = @($points + @{ recordedAt = $gpsBase.AddMilliseconds(201).ToString("o"); lat = 55.73; lon = 48.812; accuracyM = 6; source = "BROWSER" })
    Assert-DriverStatus "POST" "/api/driver/session/gps" 400 (New-GpsBatch $tooMany)
    $gpsBatch = New-GpsBatch $points
    $gpsFirst = Invoke-DriverJson "POST" "/api/driver/session/gps" $gpsBatch
    $gpsDuplicate = Invoke-DriverJson "POST" "/api/driver/session/gps" $gpsBatch
    Assert-True ($gpsFirst.accepted -eq 200 -and $gpsDuplicate.accepted -eq 200 -and $gpsDuplicate.duplicate) "GPS receipt idempotency failed"
    Assert-True ($gpsFirst.receiptId -eq $gpsDuplicate.receiptId -and $gpsFirst.payloadSha256 -eq $gpsDuplicate.payloadSha256) "GPS duplicate returned another receipt"

    $paused = Invoke-DriverJson "POST" "/api/driver/session/pause" @{ pausedAt = [DateTimeOffset]::UtcNow.ToString("o") }
    Assert-True ($paused.status -eq "PAUSED") "Driver session did not pause"
    $duringPauseTimestamp = [DateTimeOffset]::UtcNow.ToString("o")
    $duringPauseGps = Invoke-DriverJson "POST" "/api/driver/session/gps" (New-GpsBatch @(@{ recordedAt = $duringPauseTimestamp; lat = 55.7300; lon = 48.8120; accuracyM = 6; speedMps = 4; source = "BROWSER" }))
    Assert-True ($duringPauseGps.accepted -eq 0) "GPS captured during explicit pause was accepted"
    $pausedGps = Invoke-DriverJson "POST" "/api/driver/session/gps" (New-GpsBatch @(@{ recordedAt = $gpsBase.AddMilliseconds(250).ToString("o"); lat = 55.7300; lon = 48.8120; accuracyM = 6; speedMps = 0; source = "BROWSER" }))
    Assert-True ($pausedGps.accepted -eq 1) "Pre-pause offline GPS buffer was not accepted"
    $null = Invoke-DriverJson "POST" "/api/driver/session/start"

    $completed = Invoke-DriverJson "POST" "/api/driver/session/complete" @{ comment = "QA complete"; completedAt = [DateTimeOffset]::UtcNow.ToString("o") }
    Assert-True ($completed.status -eq "COMPLETED") "Driver session did not complete"
    $completedGps = Invoke-DriverJson "POST" "/api/driver/session/gps" (New-GpsBatch @(@{ recordedAt = ([DateTimeOffset]::Parse($completed.endedAt).AddMilliseconds(-1).ToString("o")); lat = 55.7315; lon = 48.8120; accuracyM = 6; speedMps = 1; source = "BROWSER" }))
    Assert-True ($completedGps.accepted -eq 1) "Completed GPS buffer was not accepted"

    $details = Invoke-Json "GET" "/api/work-sessions/$($work.id)"
    Assert-True ($details.track.Count -eq 202) "Unexpected GPS point count after idempotent uploads"
    Assert-True ($details.coverage.Count -eq 2 -and $null -ne $details.cost) "Coverage or cost was not calculated"
    $null = Invoke-Json "POST" "/api/work-sessions/$($work.id)/recalculate"
    $details = Invoke-Json "GET" "/api/work-sessions/$($work.id)"
    $roadTwoCoverage = $details.coverage | Where-Object { $_.roadId -eq $roadTwo.id } | Select-Object -First 1
    Assert-True ($null -ne $roadTwoCoverage) "Coverage row for the residential road is missing"
    $null = Invoke-Json "PATCH" "/api/work-sessions/$($work.id)/coverage/$($roadTwo.id)" @{ status = "DISPUTED"; notes = "QA manual correction"; expectedVersion = $roadTwoCoverage.version }
    Assert-Status "POST" "/api/work-sessions/$($work.id)/publish" 409
    Assert-Status "POST" "/api/work-sessions/$($work.id)/review" 400 @{ approvalStatus = "APPROVED" }

    $details = Invoke-Json "GET" "/api/work-sessions/$($work.id)"
    $rejected = Invoke-Json "POST" "/api/work-sessions/$($work.id)/review" @{ adminComment = "QA rejection"; publicComment = "Not final"; contractorClaimedAmountRub = 3000; approvalStatus = "REJECTED"; expectedVersion = $details.version }
    Assert-True ($rejected.cost.approvalStatus -eq "REJECTED" -and $null -eq $rejected.cost.approvedAmountRub) "Rejected review retained approved amount"
    Assert-Status "POST" "/api/work-sessions/$($work.id)/publish" 409
    $approvedRub = [long][Math]::Round($rejected.cost.calculatedAmountRub)
    $reviewed = Invoke-Json "POST" "/api/work-sessions/$($work.id)/review" @{ adminComment = "QA verified"; publicComment = "Проверено ответственным в автоматическом QA"; contractorClaimedAmountRub = $approvedRub + 100; approvedAmountRub = $approvedRub; approvalStatus = "ADJUSTED"; expectedVersion = $rejected.version }
    Assert-True ($reviewed.status -eq "REVIEWED") "Approved review failed"
    $reviewedPublic = Invoke-Json "GET" "/public/$slug" $null $false
    Assert-True ($null -eq $reviewedPublic.currentSession.cost) "Reviewed draft leaked before publication"

    $published = Invoke-Json "POST" "/api/work-sessions/$($work.id)/publish"
    Assert-True ($published.status -eq "PUBLISHED") "Publication failed"
    $public = Invoke-Json "GET" "/public/$slug" $null $false
    $publicJson = Json $public
    Assert-True ($public.currentSession.id -eq $work.id -and $public.currentSession.metrics.approvedAmountRub -eq $approvedRub) "Published approved amount is incorrect"
    Assert-True ($publicJson -notmatch 'internal-road-note|Sensitive QA Driver|contractorClaimedAmountRub|QA verified|accuracyM|organizationId') "Published API exposed internal data"
    Assert-Status "GET" "/public/$slug/sessions/$($work.id)" 200 $null $false

    Assert-DriverStatus "POST" "/api/driver/session/gps" 409 (New-GpsBatch @($points[0]))
    Assert-Status "POST" "/api/work-sessions/$($work.id)/recalculate" 409
    $publishedRoad = $published.coverage | Where-Object { $_.roadId -eq $roadOne.id } | Select-Object -First 1
    Assert-Status "PATCH" "/api/work-sessions/$($work.id)/coverage/$($roadOne.id)" 409 @{ status = "COVERED"; notes = "Too late"; expectedVersion = $publishedRoad.version }
    Assert-Status "POST" "/api/work-sessions/$($work.id)/review" 409 @{ approvalStatus = "APPROVED"; approvedAmountRub = $approvedRub; expectedVersion = $published.version }
    Assert-Status "POST" "/api/work-sessions/$($work.id)/publish" 409
    Assert-Status "PUT" "/api/weather-events/$($weather.id)" 409 @{ type = "MANUAL_REASON"; source = "MANUAL"; startedAt = $weatherStart.ToString("o") }
    Assert-Status "DELETE" "/api/settlements/$($settlement.id)" 409

    Write-Host "SnowOps hard QA passed: $script:Checks assertions."
} finally {
    Cleanup-QaData
}
