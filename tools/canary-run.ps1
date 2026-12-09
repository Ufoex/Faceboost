# What tools/canary.ps1 decides about a run, apart from the emulator, so it can be tried alone
# (dot-source this file and call the functions).

# The daily check's scheduled task ends a run at 2 hours; a lock older than that (with a margin)
# was left by a run Windows ended, or by a shutdown mid-run.
$LockLimit = [TimeSpan]::FromMinutes(135)

# The process holding the daily check's lock file ("<process id> <time>"), or $null when no run
# holds it: no lock, the lock is this process's own ($self), or it's stale. A lock is stale when
# its process is gone, isn't PowerShell, started after the lock was written (Windows reused the
# id: this PC always runs several pwsh processes, the Claude sessions'), or the lock is older than
# a run can be. Before 2026-11-13 only the first two counted: a reused id skipped the check every
# day, and every session waited on an emulator nothing was using.
function Get-LockHolder([string]$Path, [int]$Self, [datetime]$Now = (Get-Date)) {
    if (-not (Test-Path $Path)) { return $null }
    $parts = (Get-Content $Path -Raw).Trim() -split '\s+'
    $held = 0
    if (-not [int]::TryParse($parts[0], [ref]$held) -or $held -eq $Self) { return $null }
    $since = [datetime]::MinValue
    if ($parts.Count -lt 2 -or -not [datetime]::TryParse($parts[1], [ref]$since)) { return $null }
    if ($Now - $since -gt $LockLimit) { return $null }
    $holder = Get-Process -Id $held -ErrorAction SilentlyContinue
    if (-not $holder -or $holder.ProcessName -notmatch '^(pwsh|powershell)$') { return $null }
    if ($holder.StartTime -gt $since) { return $null }
    return $holder
}

# Moves the daily check's worktree ([Worktree], ../astryx-canary, made from [Repo] when missing) to
# the newest origin/main, with [Repo]'s local.properties, and returns its commit. The check builds
# the app there, and the scheduled task runs the script from there (canary.ps1 -FromMain): it ran
# this checkout's copy, whatever branch was checked out, and a fix merged to main didn't run until
# that branch had it (2026-11-30).
function Update-CanaryWorktree([string]$Repo, [string]$Worktree) {
    git -C $Repo fetch -q origin main
    if ($LASTEXITCODE -ne 0) { throw "git fetch failed (exit $LASTEXITCODE)" }
    if (-not (Test-Path $Worktree)) { git -C $Repo worktree add -q --detach $Worktree origin/main }
    git -C $Worktree checkout -q --detach origin/main
    if ($LASTEXITCODE -ne 0) { throw "git checkout failed in $Worktree (exit $LASTEXITCODE)" }
    $properties = Join-Path $Repo 'local.properties'
    if ((Resolve-Path $Repo).Path -ne (Resolve-Path $Worktree).Path) { Copy-Item $properties $Worktree -Force }
    (git -C $Worktree rev-parse --short HEAD).Trim()
}

# The check a hung run was in: the last "started:" line the test runner wrote ($Lines, logcat's
# TestRunner lines), or "an unknown check" when the log no longer has one (the app's logging over
# the run can push it out of logcat's buffer). It used to index into nothing there and throw,
# before the app was stopped.
function Get-HungCheck([string[]]$Lines) {
    $last = $Lines | Select-String 'started: (.+)' | Select-Object -Last 1
    if ($last) { $last.Matches[0].Groups[1].Value.Trim() } else { 'an unknown check' }
}

# This run's gaps ($Gaps, "[key] message") that every earlier run had too ($Earlier: each run's
# gaps file as text, "" for a run with none). An empty file's text is $null, and its .Contains threw
# (2026-12-01: the first run with a gap after runs with none failed its GitHub report).
function Get-LongGaps([string[]]$Gaps, [string[]]$Earlier) {
    $Gaps | Where-Object {
        $key = ($_ -split '\]')[0] + ']'
        @($Earlier | Where-Object { "$_".Contains($key) }).Count -eq @($Earlier).Count
    }
}

# The minutes the PC spent in Modern Standby between [Start] and [End], from Windows's
# Kernel-Power events ($Events: TimeCreated and Id, 506 entering standby, 507 leaving it, in any
# order; the last one before [Start] says whether the run began in it). A run in standby runs the
# emulator starved: on 2026-12-02 the PC slept from 8:54 to 10:40, the checks took 34 minutes, not
# the usual 11-13, and five failed that passed again with the PC awake.
function Get-StandbyMinutes($Events, [datetime]$Start, [datetime]$End) {
    $sorted = @($Events | Where-Object { $_.Id -in 506, 507 } | Sort-Object TimeCreated)
    $before = $sorted | Where-Object { $_.TimeCreated -le $Start } | Select-Object -Last 1
    $asleepSince = if ($before -and $before.Id -eq 506) { $Start } else { $null }
    $minutes = 0.0
    foreach ($e in ($sorted | Where-Object { $_.TimeCreated -gt $Start -and $_.TimeCreated -lt $End })) {
        if ($e.Id -eq 506 -and -not $asleepSince) { $asleepSince = $e.TimeCreated }
        elseif ($e.Id -eq 507 -and $asleepSince) {
            $minutes += ($e.TimeCreated - $asleepSince).TotalMinutes
            $asleepSince = $null
        }
    }
    if ($asleepSince) { $minutes += ($End - $asleepSince).TotalMinutes }
    [int][Math]::Round($minutes)
}

# What a finished run's checks ($Output, the test runner's text) say failed, or '' when they
# passed: the failing checks and their messages, without stack traces (a crash's line follows the
# passed checks' dots, and the class's name when it crashed in the first check). Every check stops
# at once when the debug app has no Facebook login: one line says that instead of all of them
# (2026-12-04 to 12-07: the emulator's data was wiped, its login with it, and each day's issue
# listed every check).
function Get-ChecksFailure([string]$Output) {
    if ($Output -match 'OK \(\d+ tests?\)') { return '' }
    if ($Output -match 'Not logged in to Facebook') {
        return 'The debug app on the emulator is not logged in to Facebook, so no check ran: log in to ' +
            'the test account in it again (its data may have been wiped: the screen lock PIN goes with it).'
    }
    $failure = ($Output -split "`r?`n" | Where-Object {
        $_ -match '^(\S+:)?\.*(Error in|\d+\) |[a-z][a-z0-9_]*(\.[A-Za-z0-9_$]+)+(Error|Exception)|Process crashed|INSTRUMENTATION_RESULT: shortMsg|Tests run:)'
    }) -join "`n"
    if ($failure) { $failure } else { 'No test result (see the log on the PC)' }
}

# Why the scheduled task's run (canary.ps1 -Daily) shouldn't start now, or $null to start it. The
# task starts at its time and at every logon and unlock, and the run goes once a day, from [NotBefore]
# (a time of day): [LastRun] is the day of the last daily run (yyyy-MM-dd, '' for none). A locked or
# sleeping PC runs it too: this laptop sleeps in Modern Standby (network connected) once its screen
# goes off, and a whole run there passed in 13 minutes (2026-12-08). Waiting for an unlock
# (2026-12-07) skipped days the user was away; the failures blamed on standby then were a logged-out
# app (12-04 to -07) and an emulator update stopping it (12-08).
function Get-DailySkipReason([datetime]$Now, [string]$NotBefore, [string]$LastRun) {
    if ($LastRun -eq $Now.ToString('yyyy-MM-dd')) { return 'it already ran today' }
    if ($Now.TimeOfDay -lt [timespan]::Parse($NotBefore)) { return "it's before $NotBefore" }
    return $null
}
