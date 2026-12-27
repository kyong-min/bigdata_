param([Parameter(Mandatory=$true)][ValidateSet('Allow','Deny')][string]$Expected)
$ErrorActionPreference = 'Stop'
if ($env:OS -ne 'Windows_NT') { throw 'Windows is required' }
Push-Location (Join-Path $PSScriptRoot '..')
try {
    & mvn.cmd -B -ntp '-Dtest=WindowsEnrollmentTest' test-compile surefire:test
    if ($LASTEXITCODE -ne 0) { throw 'Enrollment policy tests failed' }

    $group = Get-LocalGroup -Name 'fracs-enrollers'
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = [Security.Principal.WindowsPrincipal]::new($identity)
    $direct = @(Get-LocalGroupMember -Group $group | Where-Object {
        $_.SID.Value -eq $identity.User.Value
    }).Count -gt 0
    $allowed = $direct -and $principal.IsInRole($group.SID)
    if ($allowed -ne ($Expected -eq 'Allow')) { throw 'Unexpected Windows membership or token' }

    $expectedExit = if ($allowed) { 0 } else { 3 }
    & java.exe -cp 'target/classes;target/dependency/*' registration.EnrollmentAccess
    if ($LASTEXITCODE -ne $expectedExit) { throw "Unexpected enrollment exit code $LASTEXITCODE" }
    Write-Output "PASS Windows enrollment $Expected"
} finally {
    Pop-Location
}
exit 0
