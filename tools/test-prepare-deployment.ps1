$ErrorActionPreference='Stop'
Set-Location -LiteralPath (Split-Path -Parent $PSScriptRoot)
$root=Join-Path $env:TEMP ('jebris-deploy-test-' + [guid]::NewGuid().ToString('N'))
$fixture=Join-Path $root 'repo'
$null=New-Item -ItemType Directory -Force "$fixture/tools","$fixture/src/main/java","$fixture/sql","$root/bin"
$previousPath=$env:Path
$env:Path="$root/bin;$env:Path"
$env:JEBRIS_TEST_SSH_MARKER="$root/ssh-was-called"
@'
@echo off
echo unexpected>"%JEBRIS_TEST_SSH_MARKER%"
exit /b 99
'@ | Set-Content -Encoding Ascii "$root/bin/ssh.cmd"
Copy-Item tools/prepare-deployment.ps1,tools/server_deploy.sh "$fixture/tools"
Copy-Item deploy_server.bat $fixture
Push-Location $fixture
function Expect-Exit([int]$expected, [string]$tag, [string]$output) {
    $ErrorActionPreference='Continue'
    $logs=& cmd.exe /d /c "deploy_server.bat $tag -PrepareOnly `"$output`"" 2>&1
    $actual=$LASTEXITCODE
    if ($actual -ne $expected) { throw "Expected $expected, got $actual. $logs" }
}
try {
    git init -q
    git config user.name 'Synthetic'
    git config user.email 'synthetic@example.org'
    'committed' | Set-Content -Encoding ascii src/main/java/Example.java
    'synthetic migration' | Set-Content -Encoding ascii sql/example.sql
    'config.properties' | Set-Content -Encoding ascii .gitignore
    git add -- .gitignore deploy_server.bat src sql tools
    git commit -qm 'synthetic release'
    if($LASTEXITCODE -ne 0){throw 'git commit failed'}
    git tag -a -m 'synthetic annotated release' v1.0.0
    $commit=git rev-parse HEAD
    git update-ref refs/remotes/upstream/main $commit
    'private fixture' | Set-Content -Encoding ascii src/main/java/config.properties
    Expect-Exit 0 v1.0.0 "$root/valid"
    $archive="$root/valid/release.tar.gz"
    $members=& tar.exe -tf $archive
    if($LASTEXITCODE -ne 0 -or $members -contains 'src/main/java/config.properties' -or $members -notcontains 'tools/server_deploy.sh' -or $members -notcontains 'src/main/java/Example.java'){throw 'Bad archive members'}
    if((& tar.exe -xOf $archive 'src/main/java/Example.java').Trim() -ne 'committed'){throw 'Wrong committed contents'}
    $metadata=Get-Content "$root/valid/release.txt"
    if($metadata[0] -cne 'tag=v1.0.0' -or $metadata[1] -cne "commit=$commit"){throw 'Incorrect release metadata'}
    Expect-Exit 1 v1.0.0 ''
    if(Test-Path -LiteralPath $env:JEBRIS_TEST_SSH_MARKER) { throw 'An empty preparation path attempted SSH' }

    'dirty' | Add-Content src/main/java/Example.java
    Expect-Exit 1 v1.0.0 "$root/dirty"
    git add -- src/main/java/Example.java
    Expect-Exit 1 v1.0.0 "$root/staged"
    git commit -qm 'second commit'
    Expect-Exit 1 v1.0.0 "$root/old-tag"
    Expect-Exit 1 missing "$root/missing"
    git tag v1.0.1
    'untracked fixture' | Set-Content -Encoding ascii src/extra.txt
    Expect-Exit 1 v1.0.1 "$root/untracked"
    Remove-Item -LiteralPath src/extra.txt
    git add -f -- src/main/java/config.properties
    git commit -qm 'synthetic tracked config'
    git tag v1.0.2
    Expect-Exit 1 v1.0.2 "$root/committed-config"
    foreach($name in 'dirty','staged','old-tag','missing','untracked','committed-config') {
        if(Test-Path -LiteralPath "$root/$name") { throw "Rejected case produced an archive: $name" }
    }
    'Deployment preparation: 8 cases passed (temporary repository only)'
} finally {
    Pop-Location
    $env:Path=$previousPath
    Remove-Item Env:JEBRIS_TEST_SSH_MARKER -ErrorAction SilentlyContinue
    $rootFull=(Resolve-Path -LiteralPath $root).Path
    $tempFull=[IO.Path]::GetFullPath($env:TEMP).TrimEnd('\')+'\jebris-deploy-test-'
    if($rootFull.StartsWith($tempFull,[StringComparison]::OrdinalIgnoreCase)){
        Remove-Item -LiteralPath $rootFull -Recurse -Force
    }
}
