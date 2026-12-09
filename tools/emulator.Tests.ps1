# Pester tests for tools/emulator.ps1 (compatible with Pester 3.x, the Windows inbox version).
# Run with: Invoke-Pester tools\emulator.Tests.ps1
#
# Select-OurQemu holds all the logic for which qemu-system-* processes belong to this run;
# Stop-Emulator delegates to it and handles the adb call and the wait loop.  Testing
# Select-OurQemu is enough: it is pure (no I/O, no process calls), so no mocks are needed.

$savedHome = $env:ANDROID_HOME
$env:ANDROID_HOME = 'C:\Windows' # any dir that exists; $adb/$emulatorExe paths are not called here
. "$PSScriptRoot\emulator.ps1"
$env:ANDROID_HOME = $savedHome

function FakeQemu([int]$Id) { [PSCustomObject]@{ Id = $Id } }

Describe 'Select-OurQemu' {

    Context 'includes processes that belong to this run' {

        It 'includes a process whose PID is in $Ids' {
            $result = Select-OurQemu -Candidates @(FakeQemu 1001) -Ids @(1001) -Before @()
            @($result).Count | Should Be 1
            $result.Id       | Should Be 1001
        }

        It 'includes a child process whose PID is not in $Ids and not in $Before' {
            # Regression: qemu spawned a child after the PID-diff snapshot; the old by-ID check
            # missed it. The name-based sweep catches it because its PID is not in $Before.
            $result = Select-OurQemu -Candidates @(FakeQemu 2002) -Ids @(1001) -Before @()
            @($result).Count | Should Be 1
            $result.Id       | Should Be 2002
        }

        It 'includes both a recorded PID and an un-recorded child in the same call' {
            $result = Select-OurQemu -Candidates @(FakeQemu 1001; FakeQemu 2002) -Ids @(1001) -Before @()
            @($result).Count | Should Be 2
        }

    }

    Context 'excludes processes that do not belong to this run' {

        It 'excludes a process whose PID is in $Before (a pre-existing emulator)' {
            $result = Select-OurQemu -Candidates @(FakeQemu 3003) -Ids @(1001) -Before @(3003)
            @($result).Count | Should Be 0
        }

        It 'excludes all processes when $Ids is empty (failed PID diff — no evidence of which qemu is ours)' {
            $result = Select-OurQemu -Candidates @(FakeQemu 4004) -Ids @() -Before @()
            @($result).Count | Should Be 0
        }

        It 'excludes a pre-existing process even when a new child is also present' {
            $result = Select-OurQemu -Candidates @(FakeQemu 3003; FakeQemu 2002) -Ids @(1001) -Before @(3003)
            @($result).Count | Should Be 1
            $result.Id       | Should Be 2002
        }

    }

}

Describe 'Add-ToRunJob' {

    It 'ends the processes it was given when the PowerShell process that gave them is ended' {
        # A long ping stands in for the emulator; a second PowerShell process for the daily check,
        # ended the way the scheduled task's time limit ends it (no finally, no cleanup).
        $emulator = Start-Process ping -ArgumentList '-n 120 127.0.0.1' -PassThru -WindowStyle Hidden
        $added = Join-Path $TestDrive 'added'
        $script = Join-Path $TestDrive 'holder.ps1'
        Set-Content $script ("`$env:ANDROID_HOME = 'C:\Windows'; . '$PSScriptRoot\emulator.ps1'; " +
            "Add-ToRunJob $($emulator.Id); Set-Content '$added' ok; Start-Sleep 120")
        $holder = Start-Process (Get-Process -Id $PID).Path -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$script`"" -PassThru -WindowStyle Hidden
        try {
            $until = (Get-Date).AddSeconds(60)
            while (-not (Test-Path $added) -and -not $holder.HasExited -and (Get-Date) -lt $until) { Start-Sleep -Milliseconds 200 }
            Test-Path $added | Should Be $true
            $emulator.HasExited | Should Be $false
            Stop-Process -Id $holder.Id -Force
            $emulator.WaitForExit(10000) | Should Be $true
        } finally {
            Stop-Process -Id $holder.Id, $emulator.Id -Force -ErrorAction SilentlyContinue
        }
    }

    It 'does nothing without processes' {
        { Add-ToRunJob @() } | Should Not Throw
    }

}
