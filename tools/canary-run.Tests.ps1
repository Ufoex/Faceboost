# Pester tests for tools/canary-run.ps1 (Pester 3.x, the Windows inbox version).
# Run with: powershell.exe -Command "Invoke-Pester tools\canary-run.Tests.ps1"

. "$PSScriptRoot\canary-run.ps1"

Describe 'Get-LongGaps' {

    It 'gives a gap every earlier run had too' {
        $long = @(Get-LongGaps @('[ads] no ad') @("[ads] no ad`n", "[x] y`n[ads] no ad`n"))
        $long.Count | Should Be 1
        $long[0]    | Should Be '[ads] no ad'
    }

    It 'leaves out a gap an earlier run checked' {
        @(Get-LongGaps @('[ads] no ad') @("[ads] no ad`n", "[x] y`n")).Count | Should Be 0
    }

    It 'leaves out a gap when an earlier run had no gaps at all (an empty file)' {
        # Regression: the empty file's text was $null and .Contains threw.
        $empty = Join-Path $TestDrive 'empty.txt'
        Set-Content $empty -Value @()
        @(Get-LongGaps @('[ads] no ad') @("[ads] no ad`n", "$(Get-Content $empty -Raw)")).Count | Should Be 0
    }

}

Describe 'Get-StandbyMinutes' {

    $start = [datetime]'2026-12-02 09:00'
    $end = [datetime]'2026-12-02 09:40'
    function Event([string]$At, [int]$Id) { [pscustomobject]@{ TimeCreated = [datetime]"2026-12-02 $At"; Id = $Id } }

    It 'counts the whole run when the PC was asleep before it and woke after it (2026-12-02)' {
        Get-StandbyMinutes @((Event '10:40' 507), (Event '08:54' 506)) $start $end | Should Be 40
    }

    It 'counts nothing when the PC woke before the run' {
        Get-StandbyMinutes @((Event '08:54' 506), (Event '08:58' 507)) $start $end | Should Be 0
    }

    It 'counts the standby inside the run, a sleep running past its end included' {
        $events = @((Event '09:10' 506), (Event '09:15' 507), (Event '09:30' 506))
        Get-StandbyMinutes $events $start $end | Should Be 15
    }

    It 'counts nothing without events' {
        Get-StandbyMinutes @() $start $end | Should Be 0
    }

}

Describe 'Get-ChecksFailure' {

    It 'says nothing when the checks passed' {
        Get-ChecksFailure "....`nOK (58 tests)" | Should Be ''
    }

    It 'lists the failing checks and their messages, without stack traces' {
        $output = "Error in aCheck(com.astryx.book.LiveFacebookCanaryTest):`njava.lang.AssertionError: it broke`n" +
            "`tat org.junit.Assert.fail(Assert.java:89)`nTests run: 58,  Failures: 1"
        Get-ChecksFailure $output | Should Be ("Error in aCheck(com.astryx.book.LiveFacebookCanaryTest):`n" +
            "java.lang.AssertionError: it broke`nTests run: 58,  Failures: 1")
    }

    It 'says the app is logged out in one line, not every check (2026-12-04)' {
        $one = "Error in aCheck(com.astryx.book.LiveFacebookCanaryTest):`n" +
            "java.lang.AssertionError: Not logged in to Facebook: log in in the debug app first`n"
        $said = Get-ChecksFailure ($one * 3 + 'Tests run: 3,  Failures: 3')
        $said | Should Match '^The debug app on the emulator is not logged in to Facebook'
        $said | Should Not Match 'Error in'
    }

    It 'says there was no result when the runner gave none' {
        Get-ChecksFailure '' | Should Be 'No test result (see the log on the PC)'
    }

}

Describe 'Get-DailySkipReason' {

    $now = [datetime]'2026-12-08 11:45'

    It 'runs the first time after its time' {
        Get-DailySkipReason $now '11:30' '2026-12-07' | Should Be $null
    }

    It 'runs on a PC that never ran it' {
        Get-DailySkipReason $now '11:30' '' | Should Be $null
    }

    It 'runs once a day' {
        Get-DailySkipReason $now '11:30' '2026-12-08' | Should Be 'it already ran today'
    }

    It 'waits for its time (an unlock in the morning)' {
        Get-DailySkipReason ([datetime]'2026-12-08 09:10') '11:30' '2026-12-07' | Should Be "it's before 11:30"
    }

}
