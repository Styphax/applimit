<#
.SYNOPSIS
Prüft Öffnungen und Nutzungszeit in drei Szenarien auf einem per adb verbundenen Gerät.

.DESCRIPTION
Das Telefon darf während des gesamten Laufs nicht benutzt werden. Jede fremde
Interaktion kann Vordergrundevents und damit die Messung verfälschen. Das Skript
automatisiert bewusst keine Screen-off-Szenarien, weil der Keyguard nicht per adb
entsperrt wird.
#>

[CmdletBinding()]
param(
    [string]$DeviceSerial,
    [string]$TargetPackage = "com.sec.android.app.popupcalculator",
    [int]$DurationToleranceSeconds = 5
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$script:AppPackage = "de.kilian.applimit"
$script:AccessibilityService =
    "de.kilian.applimit/de.kilian.applimit.service.AppLimitAccessibilityService"
$script:DatabaseFiles = @("app_limit.db", "app_limit.db-wal")
$script:PostFlushSeconds = 2
$script:FreshnessTimeoutSeconds = 180

function Resolve-AdbPath {
    $projectAdb = Join-Path $PSScriptRoot ".toolchain\android-sdk\platform-tools\adb.exe"
    if (Test-Path -LiteralPath $projectAdb) {
        return (Resolve-Path -LiteralPath $projectAdb).Path
    }

    $command = Get-Command adb -ErrorAction SilentlyContinue
    if ($null -eq $command) {
        throw "adb wurde weder im Projekt noch im PATH gefunden."
    }
    return $command.Source
}

function Invoke-Adb {
    param(
        [Parameter(Mandatory = $true)]
        [string[]]$AdbArguments
    )

    $output = & $script:AdbPath -s $script:DeviceSerial @AdbArguments 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "adb fehlgeschlagen: adb $($AdbArguments -join ' ')`n$($output -join "`n")"
    }
    return (($output | ForEach-Object { $_.ToString() }) -join "`n").Trim()
}

function Resolve-DeviceSerial {
    param([string]$RequestedSerial)

    $output = & $script:AdbPath devices -l 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "adb devices ist fehlgeschlagen: $($output -join "`n")"
    }

    $devices = @(
        $output |
            ForEach-Object { $_.ToString() } |
            Where-Object { $_ -match "^(\S+)\s+device(?:\s|$)" } |
            ForEach-Object { $Matches[1] }
    )

    if ($RequestedSerial) {
        if ($devices -notcontains $RequestedSerial) {
            throw "Gerät '$RequestedSerial' ist nicht im Status 'device'. Verbunden: $($devices -join ', ')"
        }
        return $RequestedSerial
    }

    if ($devices.Count -ne 1) {
        throw "Ohne -DeviceSerial muss genau ein adb-Gerät verbunden sein. Gefunden: $($devices -join ', ')"
    }
    return $devices[0]
}

function Export-RunAsFile {
    param(
        [Parameter(Mandatory = $true)]
        [string]$RemoteName,
        [Parameter(Mandatory = $true)]
        [string]$LocalPath
    )

    $stderrPath = "$LocalPath.stderr.txt"
    $arguments = @(
        "-s",
        $script:DeviceSerial,
        "exec-out",
        "run-as",
        $script:AppPackage,
        "cat",
        "databases/$RemoteName"
    )
    $startProcessArguments = @{
        FilePath = $script:AdbPath
        ArgumentList = $arguments
        RedirectStandardOutput = $LocalPath
        RedirectStandardError = $stderrPath
        NoNewWindow = $true
        Wait = $true
        PassThru = $true
    }
    $process = Start-Process @startProcessArguments

    if ($process.ExitCode -ne 0) {
        $stderr = if (Test-Path -LiteralPath $stderrPath) {
            Get-Content -Raw -LiteralPath $stderrPath
        } else {
            ""
        }
        throw "run-as-Export von $RemoteName fehlgeschlagen: $stderr"
    }
    if ((Get-Item -LiteralPath $LocalPath).Length -eq 0) {
        throw "run-as-Export von $RemoteName ergab eine leere Datei."
    }
}

function Get-RoomStateOnce {
    $tempBase = [IO.Path]::GetFullPath([IO.Path]::GetTempPath())
    $tempDirectory = Join-Path $tempBase ("applimit-verify-" + [guid]::NewGuid().ToString("N"))
    [IO.Directory]::CreateDirectory($tempDirectory) | Out-Null

    try {
        foreach ($name in $script:DatabaseFiles) {
            Export-RunAsFile -RemoteName $name -LocalPath (Join-Path $tempDirectory $name)
        }

        $databasePath = Join-Path $tempDirectory "app_limit.db"
        $query = @'
import json
import sqlite3
import sys
from pathlib import Path

database_path = Path(sys.argv[1]).resolve()
date = sys.argv[2]
package_name = sys.argv[3]
connection = sqlite3.connect(database_path.as_uri() + "?mode=ro", uri=True, timeout=5)
connection.row_factory = sqlite3.Row
integrity = connection.execute("PRAGMA integrity_check").fetchone()[0]
if integrity != "ok":
    raise RuntimeError(f"SQLite integrity_check: {integrity}")
counter = connection.execute(
    "SELECT openings, durationMillis FROM daily_counters WHERE date = ? AND packageName = ?",
    (date, package_name),
).fetchone()
session_count = connection.execute(
    "SELECT COUNT(*) FROM usage_sessions WHERE packageName = ?",
    (package_name,),
).fetchone()[0]
live_session = connection.execute(
    "SELECT 1 FROM usage_sessions WHERE packageName = ? AND isFinalized = 0",
    (package_name,),
).fetchone()
print(json.dumps({
    "openings": int(counter["openings"]) if counter else 0,
    "durationMillis": int(counter["durationMillis"]) if counter else 0,
    "sessionCount": int(session_count),
    "hasLiveSession": live_session is not None,
}))
connection.close()
'@

        $json = $query | & $script:PythonPath - $databasePath $script:DeviceDate $TargetPackage
        if ($LASTEXITCODE -ne 0) {
            throw "Lokale SQLite-Abfrage ist fehlgeschlagen."
        }
        return ($json | ConvertFrom-Json)
    } finally {
        $resolvedTemp = [IO.Path]::GetFullPath($tempDirectory)
        $tempPrefix = $tempBase.TrimEnd("\", "/") + [IO.Path]::DirectorySeparatorChar
        if ($resolvedTemp.StartsWith($tempPrefix, [StringComparison]::OrdinalIgnoreCase)) {
            Remove-Item -LiteralPath $resolvedTemp -Recurse -Force -ErrorAction SilentlyContinue
        }
    }
}

function Get-RoomState {
    $lastError = $null
    $previousState = $null
    $previousFingerprint = $null
    for ($attempt = 1; $attempt -le 5; $attempt++) {
        try {
            $state = Get-RoomStateOnce
            $fingerprint = @(
                [int]$state.openings,
                [long]$state.durationMillis,
                [long]$state.sessionCount,
                [bool]$state.hasLiveSession
            ) -join "|"
            if ($null -ne $previousState -and $fingerprint -eq $previousFingerprint) {
                return $state
            }
            $previousState = $state
            $previousFingerprint = $fingerprint
        } catch {
            $lastError = $_
        }
        if ($attempt -lt 5) {
            Start-Sleep -Milliseconds 250
        }
    }
    if ($null -ne $lastError) {
        throw "Room-Datenbank konnte nicht stabil gelesen werden: $lastError"
    }
    throw "Room-Datenbank änderte sich während aller fünf Snapshot-Versuche."
}

function Send-Home {
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        Invoke-Adb -AdbArguments @("shell", "input", "keyevent", "KEYCODE_HOME") | Out-Null
        Start-Sleep -Milliseconds 500
        $topPackage = Get-TopPackage
        if ($topPackage -ne $TargetPackage) {
            return
        }
        if ($attempt -lt 3) {
            Write-Host "  HOME-Retry: Ziel-App lag weiterhin im Vordergrund."
        }
    }
    throw "Nach drei HOME-Versuchen blieb '$TargetPackage' im Vordergrund."
}

function Get-TopPackage {
    $activities = Invoke-Adb -AdbArguments @("shell", "dumpsys", "activity", "activities")
    foreach ($pattern in @(
        "(?m)topResumedActivity=.*?\s(?<package>[A-Za-z0-9_.$]+)/(?:[A-Za-z0-9_.$]+)",
        "(?m)mResumedActivity=.*?\s(?<package>[A-Za-z0-9_.$]+)/(?:[A-Za-z0-9_.$]+)"
    )) {
        $match = [regex]::Match($activities, $pattern)
        if ($match.Success) {
            return $match.Groups["package"].Value
        }
    }
    throw "Die aktuell fortgesetzte Activity konnte nicht aus dumpsys activity ermittelt werden."
}

function Start-TargetApp {
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        $startOutput = Invoke-Adb -AdbArguments @(
            "shell",
            "am",
            "start",
            "-W",
            "-S",
            "-n",
            $script:TargetActivity
        )
        if ($startOutput -notmatch "(?m)^Status:\s*ok\s*$") {
            throw "am start hat die Ziel-App nicht eindeutig gestartet:`n$startOutput"
        }
        Start-Sleep -Milliseconds 500
        $topPackage = Get-TopPackage
        if ($topPackage -eq $TargetPackage) {
            return
        }
        if ($attempt -lt 3) {
            Write-Host "  Start-Retry: '$topPackage' lag noch im Vordergrund."
            Start-Sleep -Milliseconds 500
        }
    }
    throw "Nach drei Startversuchen ist '$topPackage' statt '$TargetPackage' im Vordergrund."
}

function Wait-WhileTargetStays {
    param(
        [Parameter(Mandatory = $true)][ValidateSet("Foreground", "Background")][string]$State,
        [Parameter(Mandatory = $true)][int]$Seconds
    )

    $stopwatch = [Diagnostics.Stopwatch]::StartNew()
    while ($stopwatch.Elapsed.TotalSeconds -lt $Seconds) {
        $remainingMillis = ($Seconds * 1000) - $stopwatch.ElapsedMilliseconds
        Start-Sleep -Milliseconds ([int][math]::Max(1, [math]::Min(500, $remainingMillis)))
        $topPackage = Get-TopPackage
        if (($topPackage -eq $TargetPackage) -ne ($State -eq "Foreground")) {
            throw "'$topPackage' kam unerwartet in den Vordergrund. Das Telefon wurde möglicherweise benutzt."
        }
    }
}

function Wait-ForFreshOpening {
    # Force a real non-target window transition first. If HOME is already visible,
    # another HOME key event may not emit an accessibility event and a stale live
    # target session from an interrupted earlier run would otherwise stay active.
    $appLimitStart = Invoke-Adb -AdbArguments @(
        "shell",
        "am",
        "start",
        "-W",
        "-n",
        "$($script:AppPackage)/.MainActivity"
    )
    if ($appLimitStart -notmatch "(?m)^Status:\s*ok\s*$") {
        throw "AppLimit konnte für die Vorbedingung nicht geöffnet werden:`n$appLimitStart"
    }
    Start-Sleep -Milliseconds 500
    Send-Home
    Start-Sleep -Seconds 1
    Write-Host "  Warte, bis die letzte Session der Ziel-App abgeschlossen ist (bis etwa 60 s)."
    $stopwatch = [Diagnostics.Stopwatch]::StartNew()
    while ($stopwatch.Elapsed.TotalSeconds -lt $script:FreshnessTimeoutSeconds) {
        if ((Get-TopPackage) -eq $TargetPackage) {
            Write-Host "  Ziel-App wurde erneut geöffnet, Wartezeit beginnt von vorn."
            Send-Home
        } elseif (-not (Get-RoomState).hasLiveSession) {
            return
        }
        Start-Sleep -Seconds 1
    }

    throw (
        "Innerhalb von $($script:FreshnessTimeoutSeconds) s entstand keine stabil " +
        "finalisierte Ziel-App-Session. Telefoninteraktion oder ein fremder Start liegt nahe."
    )
}

function Invoke-Scenario {
    param(
        [Parameter(Mandatory = $true)][int]$Number,
        [Parameter(Mandatory = $true)][string]$Name,
        [Parameter(Mandatory = $true)][int]$ExpectedOpenings,
        [Parameter(Mandatory = $true)][int]$ExpectedDurationSeconds,
        [Parameter(Mandatory = $true)][scriptblock]$Action
    )

    Write-Host ""
    Write-Host "Szenario ${Number}: $Name" -ForegroundColor Cyan
    try {
        Wait-ForFreshOpening
        $before = Get-RoomState
        if ($before.hasLiveSession) {
            throw "Die Baseline enthält noch eine offene Ziel-App-Session."
        }
        & $Action
        Start-Sleep -Seconds $script:PostFlushSeconds
        $after = Get-RoomState

        $openingDelta = [int]$after.openings - [int]$before.openings
        $sessionDelta = [long]$after.sessionCount - [long]$before.sessionCount
        $durationDelta = [long]$after.durationMillis - [long]$before.durationMillis
        $expectedDurationMillis = $ExpectedDurationSeconds * 1000L
        $toleranceMillis = $DurationToleranceSeconds * 1000L
        $durationPass = [math]::Abs($durationDelta - $expectedDurationMillis) -le $toleranceMillis
        $pass =
            $openingDelta -eq $ExpectedOpenings -and
            $sessionDelta -eq $ExpectedOpenings -and
            $durationPass
        $measurement = (
            "Öffnungen +{0}, Sessions +{1} (je erwartet +{2}), Zeit +{3:N1} s (erwartet ca. {4} s)" -f
            $openingDelta,
            $sessionDelta,
            $ExpectedOpenings,
            ($durationDelta / 1000.0),
            $ExpectedDurationSeconds
        )

        if ($pass) {
            Write-Host "[PASS] $measurement" -ForegroundColor Green
        } else {
            Write-Host "[FAIL] $measurement" -ForegroundColor Red
        }
        return [pscustomobject]@{ Number = $Number; Passed = $pass; Detail = $measurement }
    } catch {
        $detail = $_.Exception.Message
        Write-Host "[FAIL] $detail" -ForegroundColor Red
        return [pscustomobject]@{ Number = $Number; Passed = $false; Detail = $detail }
    }
}

$script:AdbPath = Resolve-AdbPath
$script:DeviceSerial = Resolve-DeviceSerial -RequestedSerial $DeviceSerial
$pythonCommand = Get-Command python -ErrorAction SilentlyContinue
if ($null -eq $pythonCommand) {
    throw "Python 3 wird für die lokale SQLite-Auswertung benötigt."
}
$script:PythonPath = $pythonCommand.Source
$script:DeviceDate = Invoke-Adb -AdbArguments @("shell", "date", "+%F")

Write-Host "AppLimit Geräte-Verifikation" -ForegroundColor Cyan
Write-Host "Gerät: $($script:DeviceSerial)"
Write-Host "Ziel-App: $TargetPackage"
Write-Warning "Telefon bis zum Ende NICHT benutzen. Fremde Interaktionen verfälschen die Messung."

$resolvedActivity = Invoke-Adb -AdbArguments @(
    "shell",
    "cmd",
    "package",
    "resolve-activity",
    "--brief",
    "-c",
    "android.intent.category.LAUNCHER",
    $TargetPackage
)
$script:TargetActivity = @(
    $resolvedActivity -split "`r?`n" |
        Where-Object { $_ -match ("^" + [regex]::Escape($TargetPackage) + '/[A-Za-z0-9_.$]+$') }
) | Select-Object -Last 1
if (-not $script:TargetActivity) {
    throw "Für '$TargetPackage' wurde keine Launcher-Activity gefunden: $resolvedActivity"
}

$enabledServices = Invoke-Adb -AdbArguments @(
    "shell",
    "settings",
    "get",
    "secure",
    "enabled_accessibility_services"
)
if ($enabledServices -notmatch [regex]::Escape($script:AccessibilityService)) {
    throw "Der AppLimit AccessibilityService ist nicht aktiviert."
}

Invoke-Adb -AdbArguments @("shell", "run-as", $script:AppPackage, "true") | Out-Null
$powerState = Invoke-Adb -AdbArguments @("shell", "dumpsys", "power")
if ($powerState -notmatch "mWakefulness=Awake") {
    throw "Das Gerät ist nicht wach. Bitte Bildschirm einschalten und entsperren."
}
$windowPolicy = Invoke-Adb -AdbArguments @("shell", "dumpsys", "window", "policy")
if ($windowPolicy -match "(?m)^\s*(?:showing|mIsShowing)=true\s*$") {
    throw "Der Keyguard ist aktiv. Bitte das Gerät entsperren."
}

$originalScreenTimeout =
    Invoke-Adb -AdbArguments @("shell", "settings", "get", "system", "screen_off_timeout")
$results = @()

try {
    Invoke-Adb -AdbArguments @(
        "shell",
        "settings",
        "put",
        "system",
        "screen_off_timeout",
        "600000"
    ) | Out-Null

    $scenario1 = @{
        Number = 1
        Name = "Einfache Zeitmessung"
        ExpectedOpenings = 1
        ExpectedDurationSeconds = 30
        Action = {
            Start-TargetApp
            Wait-WhileTargetStays -State Foreground -Seconds 30
            Send-Home
        }
    }
    $results += Invoke-Scenario @scenario1

    $scenario2 = @{
        Number = 2
        Name = "30-s-App-Wechsel bleibt eine Öffnung"
        ExpectedOpenings = 1
        ExpectedDurationSeconds = 20
        Action = {
            Start-TargetApp
            Wait-WhileTargetStays -State Foreground -Seconds 10
            Send-Home
            Wait-WhileTargetStays -State Background -Seconds 30
            Start-TargetApp
            Wait-WhileTargetStays -State Foreground -Seconds 10
            Send-Home
        }
    }
    $results += Invoke-Scenario @scenario2

    $scenario3 = @{
        Number = 3
        Name = "61-s-App-Wechsel erzeugt zwei Öffnungen"
        ExpectedOpenings = 2
        ExpectedDurationSeconds = 20
        Action = {
            Start-TargetApp
            Wait-WhileTargetStays -State Foreground -Seconds 10
            Send-Home
            Wait-WhileTargetStays -State Background -Seconds 61
            Start-TargetApp
            Wait-WhileTargetStays -State Foreground -Seconds 10
            Send-Home
        }
    }
    $results += Invoke-Scenario @scenario3
} finally {
    if ($originalScreenTimeout -match "^\d+$") {
        Invoke-Adb -AdbArguments @(
            "shell",
            "settings",
            "put",
            "system",
            "screen_off_timeout",
            $originalScreenTimeout
        ) | Out-Null
    }
    Send-Home
}

Write-Host ""
Write-Host "Ergebnisübersicht" -ForegroundColor Cyan
foreach ($result in $results) {
    $label = if ($result.Passed) { "PASS" } else { "FAIL" }
    $color = if ($result.Passed) { "Green" } else { "Red" }
    Write-Host "[$label] Szenario $($result.Number): $($result.Detail)" -ForegroundColor $color
}

if (@($results | Where-Object { -not $_.Passed }).Count -gt 0) {
    exit 1
}
exit 0
