# Jebris test runner (Windows) — same behavior as tools/run-tests.sh.
# No Oracle or Tomcat needed. Use -FetchServletApi or set JEBRIS_SERVLET_API for a full compile.
param([switch]$FetchServletApi)

$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath (Join-Path $PSScriptRoot '..')

function Assert-ServletApi([string]$Path) {
  if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) {
    throw "[run-tests] Servlet API JAR not found: $Path"
  }
  $actual = (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash
  if ($actual -ne $servletSha256) {
    throw "[run-tests] SHA-256 mismatch for $Path (expected $servletSha256, got $actual)"
  }
}

$servletApi = $env:JEBRIS_SERVLET_API
if ($servletApi -or $FetchServletApi) {
  $servletSha256, $servletArtifact = (Get-Content -Raw tools/servlet-api.sha256).Trim() -split '\s+', 2
  if (-not $servletApi) {
    $cache = 'build/dependencies'
    $servletApi = Join-Path $cache (Split-Path -Leaf $servletArtifact)
    if (-not (Test-Path -LiteralPath $servletApi)) {
      New-Item -ItemType Directory -Force $cache | Out-Null
      $tempJar = Join-Path $cache ([IO.Path]::GetRandomFileName())
      try {
        $url = "https://repo.maven.apache.org/maven2/$servletArtifact"
        Write-Host "[run-tests] downloading $url"
        Invoke-WebRequest -UseBasicParsing -MaximumRedirection 0 -TimeoutSec 60 -Uri $url -OutFile $tempJar
        Assert-ServletApi $tempJar
        Move-Item -LiteralPath $tempJar -Destination $servletApi -Force
      } finally {
        if (Test-Path -LiteralPath $tempJar) { Remove-Item -LiteralPath $tempJar -Force }
      }
    }
  }
  Assert-ServletApi $servletApi
}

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

if ($servletApi) {
  $all = Get-ChildItem -Recurse src/main/java -Filter *.java | ForEach-Object { $_.FullName }
  Write-Host "[run-tests] compiling all $($all.Count) main sources with verified $(Split-Path -Leaf $servletArtifact)"
  $allfile = 'build/all-sources.txt'
  ($all | ForEach-Object { '"' + ($_ -replace '\\','/') + '"' }) | Set-Content -Encoding ascii $allfile
  & javac -encoding UTF-8 --release 17 -proc:none -cp $servletApi -d build/full-check "@$allfile"
  if ($LASTEXITCODE -ne 0) { exit 1 }
} else {
  Write-Host '[run-tests] skip full compile check (use -FetchServletApi or set JEBRIS_SERVLET_API)'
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
