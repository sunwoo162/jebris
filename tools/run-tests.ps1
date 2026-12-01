# Jebris test runner (Windows) — same behavior as tools/run-tests.sh.
# No Oracle, no Tomcat needed. Set $env:JEBRIS_SERVLET_API to a servlet-api jar for a full compile check.
$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '..')

$out = 'build/test-classes'
if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory -Force $out | Out-Null

$main = Get-ChildItem -Recurse src/main/java -Filter *.java |
  Where-Object { -not (Select-String -Path $_.FullName -Pattern 'jakarta\.servlet|javax\.servlet' -Quiet) } |
  ForEach-Object { $_.FullName }
$tests = Get-ChildItem -Recurse src/test/java -Filter *.java | ForEach-Object { $_.FullName }

Write-Host "[run-tests] compiling $($main.Count) main sources (servlet-free) + $($tests.Count) test sources"
# javac argfile avoids PowerShell array-splatting issues and long command lines.
$argfile = 'build/test-sources.txt'
($main + $tests | ForEach-Object { '"' + ($_ -replace '\\','/') + '"' }) | Set-Content -Encoding ascii $argfile
& javac -encoding UTF-8 --release 17 -d $out "@$argfile"
if ($LASTEXITCODE -ne 0) { exit 1 }

if ($env:JEBRIS_SERVLET_API) {
  Write-Host "[run-tests] full compile check with $env:JEBRIS_SERVLET_API"
  $all = Get-ChildItem -Recurse src/main/java -Filter *.java | ForEach-Object { $_.FullName }
  $allfile = 'build/all-sources.txt'
  ($all | ForEach-Object { '"' + ($_ -replace '\\','/') + '"' }) | Set-Content -Encoding ascii $allfile
  & javac -encoding UTF-8 --release 17 -cp $env:JEBRIS_SERVLET_API -d build/full-check "@$allfile"
  if ($LASTEXITCODE -ne 0) { exit 1 }
} else {
  Write-Host '[run-tests] skip full compile check (set JEBRIS_SERVLET_API to a servlet-api jar)'
}

$pass = 0; $fail = 0
$root = (Resolve-Path src/test/java).Path
foreach ($f in $tests) {
  $cls = $f.Substring($root.Length + 1) -replace '\.java$','' -replace '[\\/]','.'
  if ($cls -notlike '*Test') { continue }
  & java -cp $out $cls
  if ($LASTEXITCODE -eq 0) { $pass++ } else { Write-Host "[run-tests] FAIL $cls"; $fail++ }
}
Write-Host "[run-tests] test classes passed=$pass failed=$fail"
if ($fail -ne 0 -or $pass -eq 0) { exit 1 }
