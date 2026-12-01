[CmdletBinding()]
param(
    [Parameter(Mandatory = $true, Position = 0)]
    [ValidatePattern('\A[A-Za-z0-9][A-Za-z0-9._-]{0,79}\z')]
    [string] $Tag,

    [ValidateNotNullOrEmpty()]
    [string] $PrepareOnly
)

$ErrorActionPreference = 'Stop'
$repository = Split-Path -Parent $PSScriptRoot
$prepareMode = $PSBoundParameters.ContainsKey('PrepareOnly')
if ($prepareMode -and [string]::IsNullOrWhiteSpace($PrepareOnly)) {
    throw 'A preparation directory is required.'
}

function Invoke-CheckedNative {
    param([string] $Command, [string[]] $Arguments)

    & $Command @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "$Command failed (exit $LASTEXITCODE)."
    }
}

Push-Location -LiteralPath $repository
$work = $null
try {
    $dirty = Invoke-CheckedNative git @('status', '--porcelain=v1', '--untracked-files=all', '--ignore-submodules=none')
    if ($dirty) { throw 'Commit or remove all uncommitted changes before preparing a release.' }

    $commit = Invoke-CheckedNative git @('rev-parse', '--verify', "refs/tags/$Tag^{commit}")
    $head = Invoke-CheckedNative git @('rev-parse', '--verify', 'HEAD^{commit}')
    if ($commit -cne $head) { throw 'The requested tag must point to the checked-out commit.' }

    $paths = @('src', 'sql', 'tools/server_deploy.sh')
    $tracked = Invoke-CheckedNative git (@('ls-tree', '-r', '--full-tree', $commit, '--') + $paths)
    if ($tracked -match '^120000 |^160000 |\t(?:.*\/)?(?:config\.properties|local\.bat|\.env(?:\.[^/]*)?)$') {
        throw 'Release sources contain a symlink, submodule or local configuration file.'
    }

    if ($prepareMode) {
        $destination = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($PrepareOnly)
        if (Test-Path -LiteralPath $destination) { throw 'The preparation directory must be new.' }
        $null = New-Item -ItemType Directory -Path $destination
    } else {
        Invoke-CheckedNative git @('merge-base', '--is-ancestor', $commit, 'refs/remotes/upstream/main')
        $work = Join-Path ([System.IO.Path]::GetTempPath()) ('jebris-release-' + [guid]::NewGuid().ToString('N'))
        $destination = $work
        $null = New-Item -ItemType Directory -Path $destination
    }

    $archive = Join-Path $destination 'release.tar.gz'
    Invoke-CheckedNative git (@('archive', '--format=tar.gz', "--output=$archive", $commit, '--') + $paths)
    [IO.File]::WriteAllText((Join-Path $destination 'release.txt'), "tag=$Tag`ncommit=$commit`n")
    Write-Output "Prepared $Tag ($commit)."

    if ($prepareMode) { return }

    $server = 'ubuntu@ssh.gsmsv.site'
    $sshOptions = @('-o', 'BatchMode=yes', '-o', 'ConnectTimeout=15')
    $remote = Invoke-CheckedNative ssh ($sshOptions + @('-p', '24182', $server, 'mktemp -d /tmp/jebris-release.XXXXXXXXXX'))
    if ($remote -cnotmatch '\A/tmp/jebris-release\.[A-Za-z0-9]{10}\z') {
        throw 'The server returned an invalid release directory.'
    }
    try {
        Invoke-CheckedNative scp ($sshOptions + @('-P', '24182', $archive, (Join-Path $destination 'release.txt'), "${server}:$remote/"))
        Invoke-CheckedNative ssh ($sshOptions + @('-p', '24182', $server,
            "tar -xzf '$remote/release.tar.gz' -C '$remote' && sudo bash '$remote/tools/server_deploy.sh' '$remote'"))
    } finally {
        & ssh @sshOptions -p 24182 $server "rm -rf -- '$remote'"
        if ($LASTEXITCODE -ne 0) { Write-Warning "Temporary release directory cleanup failed: $remote" }
    }
} finally {
    Pop-Location
    if ($work -and (Test-Path -LiteralPath $work)) {
        $resolvedWork = (Resolve-Path -LiteralPath $work).Path
        $tempPrefix = [IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\') + '\'
        if ($resolvedWork.StartsWith($tempPrefix + 'jebris-release-', [StringComparison]::OrdinalIgnoreCase)) {
            Remove-Item -LiteralPath $resolvedWork -Recurse -Force
        }
    }
}
