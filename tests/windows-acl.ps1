# Run on a local NTFS volume with JDK 21+ and Maven. No database or native AI files required.
$ErrorActionPreference = 'Stop'
if ($env:OS -ne 'Windows_NT') { throw 'Windows is required' }
Push-Location (Join-Path $PSScriptRoot '..')
$folder = Join-Path ([IO.Path]::GetTempPath()) ('fracs-acl-' + [guid]::NewGuid())
$created = $false
try {
    & mvn.cmd -B -ntp '-Dtest=PrivateFilesTest' test-compile surefire:test
    if ($LASTEXITCODE -ne 0) { throw 'Java ACL creation tests failed' }
    $cp = 'target/classes;target/dependency/*'
    & java.exe -cp $cp util.PrivateFiles --init-dir $folder
    if ($LASTEXITCODE -ne 0) { throw 'Private directory creation failed' }
    $created = $true
    $acl = Get-Acl -LiteralPath $folder
    if (-not $acl.AreAccessRulesProtected) { throw 'Directory inherits parent permissions' }
    $me = [Security.Principal.WindowsIdentity]::GetCurrent().User
    if ($acl.GetOwner([Security.Principal.SecurityIdentifier]).Value -ne $me.Value) {
        throw 'Unexpected directory owner'
    }
    $file = Join-Path $folder 'synthetic.txt'
    [IO.File]::WriteAllText($file, 'test fixture')
    & java.exe -cp $cp util.PrivateFiles --check $file
    if ($LASTEXITCODE -ne 0) { throw 'Private inherited ACL was rejected' }

    $everyone = [Security.Principal.SecurityIdentifier]::new('S-1-1-0')
    $rule = [Security.AccessControl.FileSystemAccessRule]::new($everyone, 'Read', 'Allow')
    $acl = Get-Acl -LiteralPath $file
    $acl.AddAccessRule($rule)
    Set-Acl -LiteralPath $file -AclObject $acl
    & java.exe -cp $cp util.PrivateFiles --check $file
    if ($LASTEXITCODE -ne 1) { throw 'Expected rejection of Everyone read access' }
    Write-Output 'PASS protected directory, inherited private file and excessive ACL rejection'
} finally {
    if ($created) { Remove-Item -LiteralPath $folder -Recurse -Force }
    Pop-Location
}
