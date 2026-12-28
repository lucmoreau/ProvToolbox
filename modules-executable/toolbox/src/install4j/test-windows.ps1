# Installs provconvert silently, exercises it, and uninstalls it.
# Usage: pwsh test-windows.ps1 path\to\provconvert_windows-x64_VERSION.exe
param([Parameter(Mandatory = $true)][string]$Installer)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false

function Check([bool]$ok, [string]$what) {
    if (-not $ok) { throw "FAILED: $what" }
    Write-Host "ok: $what"
}
function UserPathEntries {
    # @() keeps a single entry an array
    @(([string][Environment]::GetEnvironmentVariable('Path', 'User')) -split ';' |
        Where-Object { $_ } | ForEach-Object { $_.TrimEnd('\') })
}
function RunAndWait([string]$exe, [string[]]$arguments) {
    $p = Start-Process -FilePath $exe -ArgumentList $arguments -Wait -PassThru
    $p.ExitCode
}

# Where the installer really put things, and its own log.
function ShowDiagnostics {
    Write-Host "LOCALAPPDATA=$env:LOCALAPPDATA USERPROFILE=$env:USERPROFILE TEMP=$env:TEMP"
    $roots = $env:LOCALAPPDATA, $env:APPDATA, $env:ProgramFiles, ${env:ProgramFiles(x86)}, $env:USERPROFILE
    $found = @($roots | ForEach-Object {
        Get-ChildItem -Path $_ -Recurse -Depth 4 -Force -Filter 'provconvert*' -ErrorAction SilentlyContinue
    } | Select-Object -ExpandProperty FullName -Unique)
    Write-Host "provconvert files found: $($found.Count)"
    $found | Out-Host
    $logs = @($found | ForEach-Object { Join-Path $_ '.install4j\installation.log' } | Where-Object { Test-Path $_ })
    $logs += @(Get-ChildItem $env:TEMP -Force -Filter 'i4j_log*' -ErrorAction SilentlyContinue |
        Select-Object -ExpandProperty FullName)
    foreach ($log in $logs) { Write-Host "--- $log"; Get-Content $log | Where-Object { $_ -notmatch 'Install file:|File options' } | Out-Host }
}

$Installer = (Resolve-Path $Installer).Path
# install4j uses the first of these if the Programs folder exists, else the second.
$candidates = @('Programs\provconvert', 'provconvert') | ForEach-Object { Join-Path $env:LOCALAPPDATA $_ }
Check (@($candidates | Where-Object { Test-Path $_ }).Count -eq 0) 'provconvert is not already installed'
$expected = if (Test-Path (Join-Path $env:LOCALAPPDATA 'Programs')) { $candidates[0] } else { $candidates[1] }
$before = @(UserPathEntries)

# Hide any Java on this machine, so that only the bundled one can be used.
Get-ChildItem env: | Where-Object { $_.Name -match '^(JAVA_HOME|JDK_HOME|JAVACMD)' } |
    ForEach-Object { Remove-Item "env:$($_.Name)" }

Check ((RunAndWait $Installer @('-q', '-Dinstall4j.keepLog=true')) -eq 0) 'silent install'
$installed = @($candidates | Where-Object { Test-Path "$_\bin\provconvert.exe" })
if ($installed.Count -ne 1) { ShowDiagnostics }
Check ($installed.Count -eq 1) "installed for the current user only: $installed"
$dir = $installed[0]
Check ($dir -eq $expected) "installed in $expected"
$bin = Join-Path $dir 'bin'
Check (Test-Path "$bin\provconvert.exe") 'provconvert.exe installed'
Check (Test-Path "$bin\prov-template-process.exe") 'prov-template-process.exe installed'
Check (Test-Path "$dir\jre\bin\java.exe") 'Java bundled'
Check (@(UserPathEntries | Where-Object { $_ -eq $bin }).Count -eq 1) 'bin directory on the user PATH'

# What a newly opened shell would see, minus any directory holding java.exe.
$machine = [Environment]::GetEnvironmentVariable('Path', 'Machine') -split ';'
$env:Path = (@($machine) + @(UserPathEntries) | Where-Object {
    $_ -and -not (Test-Path (Join-Path ([Environment]::ExpandEnvironmentVariables($_)) 'java.exe'))
}) -join ';'
Check ($null -eq (Get-Command java -ErrorAction SilentlyContinue)) 'no other Java visible'
Check ((Get-Command provconvert).Source -eq "$bin\provconvert.exe") 'provconvert found through PATH'

$work = Join-Path ([IO.Path]::GetTempPath()) "prov convert test $PID"
New-Item -ItemType Directory $work | Out-Null
Push-Location $work
try {
    @'
document
prefix ex <http://example.org/>
entity(ex:e1)
activity(ex:a1,-,-)
wasGeneratedBy(ex:e1,ex:a1,-)
endDocument
'@ | Set-Content -Encoding ascii 'in file.provn'
    foreach ($format in 'json', 'jsonld', 'provn') {
        & provconvert -infile 'in file.provn' -outfile "out file.$format"
        Check ($LASTEXITCODE -eq 0) "convert to $format"
        Check ((Get-Content -Raw "out file.$format") -match 'wasGeneratedBy|Generation') "$format output has the generation"
    }
    & provconvert -infile 'missing.provn' -outfile 'never.json' 2>$null
    Check ($LASTEXITCODE -ne 0) 'missing input is reported as an error'
    if (Get-Command dot -ErrorAction SilentlyContinue) {
        & provconvert -infile 'in file.provn' -outfile 'out file.svg'
        Check ($LASTEXITCODE -eq 0) 'convert to svg'
    } else { Write-Host 'skipped: svg (Graphviz is not installed)' }
} finally { Pop-Location; Remove-Item -Recurse -Force $work }

Check ((RunAndWait $Installer @('-q')) -eq 0) 'install again over the top'
Check (@(UserPathEntries | Where-Object { $_ -eq $bin }).Count -eq 1) 'PATH entry not duplicated'

Check ((RunAndWait "$dir\uninstall.exe" @('-q')) -eq 0) 'silent uninstall'
# The uninstaller can finish deleting itself just after it exits.
foreach ($i in 1..60) { if (-not (Test-Path $dir)) { break }; Start-Sleep 1 }
if (Test-Path $dir) { Get-ChildItem -Recurse $dir | Select-Object -First 20 | Out-Host }
Check (-not (Test-Path $dir)) 'installation directory removed'
Check ((@(UserPathEntries) -join ';') -eq ($before -join ';')) 'user PATH restored'
Write-Host 'All checks passed.'
# Otherwise the caller sees the exit code of the last provconvert, which had to fail.
exit 0
