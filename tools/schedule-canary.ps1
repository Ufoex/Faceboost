<#
.SYNOPSIS
  Registers the daily live Facebook check on this PC: a Windows scheduled task, "Astryxbook daily
  Facebook check", that runs tools/canary.ps1 every day (-Remove takes it off): main's newest copy,
  from the check's worktree (../astryx-canary, -FromMain), whatever branch this checkout is on.

.DESCRIPTION
  The check runs on this PC's emulator, where the debug app is logged in to the test account
  (log in by hand once): no cookies to copy, so nothing to renew. GitHub's emulators replayed that
  login's cookies from a new machine each run, and Facebook ended the session every few days.
  The task runs while you're logged on, hidden. It starts at -At and at every logon and unlock,
  and the run (canary.ps1 -Daily) goes once a day, from -At on, locked or asleep alike: this
  laptop's Modern Standby keeps the network and runs it (all checks passed in 13 minutes there,
  2026-12-08). The task doesn't wake the PC (its wake came 46 minutes late, 2026-12-04 to -07) and
  nothing keeps it awake; a PC switched off or hibernating at -At runs it when it's back (logon,
  unlock, StartWhenAvailable). A run takes about 15-25 minutes; it starts the emulator headless and
  stops it after (an emulator already running is used and left running).

.PARAMETER At
  The time of day, local, the run may start from (default 11:30).
.PARAMETER Chat
  The test account's chat for the Messages layer checks (canary.ps1 -Chat).
.PARAMETER Pin
  The emulator's screen lock PIN (canary.ps1 -Pin).
.PARAMETER Remove
  Takes the task off.
#>
param(
    [string]$At = '11:30',
    [string]$Chat = '',
    [string]$Pin = $env:ASTRYX_EMULATOR_PIN,
    [switch]$Remove
)

$ErrorActionPreference = 'Stop'
$name = 'Astryxbook daily Facebook check'

if ($Remove) {
    Unregister-ScheduledTask -TaskName $name -Confirm:$false
    Write-Host "Removed the task '$name'"
    return
}

# Run from the check's own worktree, on main whatever branch this checkout is on, moved to the
# newest main by -FromMain before each run (Update-CanaryWorktree).
. "$PSScriptRoot\canary-run.ps1"
$repo = (Resolve-Path "$PSScriptRoot\..").Path
$worktree = Join-Path (Split-Path $repo -Parent) 'astryx-canary'
Write-Host "Moving $worktree to main: $(Update-CanaryWorktree $repo $worktree)"
$canary = Join-Path $worktree 'tools\canary.ps1'
$arguments = "-NoProfile -WindowStyle Hidden -File `"$canary`" -FromMain -Daily -NotBefore $At" +
    $(if ($Chat) { " -Chat `"$Chat`"" } else { '' }) +
    $(if ($Pin) { " -Pin `"$Pin`"" } else { '' })
$action = New-ScheduledTaskAction -Execute (Get-Command pwsh).Source -Argument $arguments -WorkingDirectory (Split-Path $canary -Parent)
# At its time, and at each logon and unlock (canary.ps1 -Daily decides whether a start runs).
$user = "$env:USERDOMAIN\$env:USERNAME"
$unlockClass = Get-CimClass -Namespace ROOT\Microsoft\Windows\TaskScheduler -ClassName MSFT_TaskSessionStateChangeTrigger
$triggers = @(
    (New-ScheduledTaskTrigger -Daily -At $At),
    (New-ScheduledTaskTrigger -AtLogOn -User $user),
    (New-CimInstance -CimClass $unlockClass -ClientOnly -Property @{ StateChange = 8; UserId = $user }) # 8: session unlock
)
$settings = New-ScheduledTaskSettingsSet -StartWhenAvailable -RunOnlyIfNetworkAvailable -MultipleInstances IgnoreNew `
    -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -ExecutionTimeLimit (New-TimeSpan -Hours 2)
$principal = New-ScheduledTaskPrincipal -UserId $user -LogonType Interactive
Register-ScheduledTask -TaskName $name -Action $action -Trigger $triggers -Settings $settings -Principal $principal `
    -Description 'Runs Astryxbook''s live checks against Facebook on the emulator and reports to GitHub (tools/canary.ps1).' -Force | Out-Null
Write-Host "Registered '$name': daily from $At, locked or asleep alike. Logs: $env:LOCALAPPDATA\Astryxbook\canary"
Write-Host "Run it now: Start-ScheduledTask -TaskName '$name'"
