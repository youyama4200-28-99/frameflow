[CmdletBinding()]
param(
    [string]$PythonExe = 'python.exe',
    [string]$ExistingModelDirectory
)

$ErrorActionPreference = 'Stop'

$basePython = (Get-Command -Name $PythonExe -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
& $basePython -B -I -c "import platform, sys; sys.exit(0 if sys.platform == 'win32' and platform.python_implementation() == 'CPython' and sys.version_info[:2] == (3, 13) and platform.machine().upper() == 'AMD64' else 1)"
if ($LASTEXITCODE -ne 0) { throw 'The verified runtime requires Windows x64 and 64-bit CPython 3.13.' }
foreach ($tool in @('ffmpeg.exe', 'ffprobe.exe')) {
    if (-not (Get-Command -Name $tool -CommandType Application -ErrorAction SilentlyContinue)) {
        throw "$tool is required on PATH. Install FFmpeg before running this script."
    }
}
if ([string]::IsNullOrWhiteSpace($env:LOCALAPPDATA)) { throw 'LOCALAPPDATA is unavailable.' }

$modelRevision = '07a4b0bc751cb64fecd2b661c048c1dd98d69444'
$modelSource = "https://huggingface.co/wkcn/TinyCLIP-ViT-39M-16-Text-19M-YFCC15M/resolve/$modelRevision"
$modelFiles = [ordered]@{
    'config.json'              = @{ Bytes = 4602; Sha256 = 'DE47E9E12875C7ABB6E0DDD13B5B0F54851B96CEFA5C2ED3AAB881E3EFD1647B' }
    'preprocessor_config.json' = @{ Bytes = 316; Sha256 = '910E70B3956AC9879EBC90B22FB3BC8A75B6A0677814500101A4C072BD7857BD' }
    'tokenizer.json'            = @{ Bytes = 2224041; Sha256 = 'B556AC8C99757FFB677208AF34BC8C6721572114111A6E0AAF5FA69FF0B8D842' }
    'model.safetensors'         = @{ Bytes = 332443148; Sha256 = '112BDFB07EBC8994E9AFBA7A2A314E278493A675033595CF48E54CF8A17AE587' }
}

function Test-VerifiedFile([string]$Path, [hashtable]$Expected) {
    (Test-Path -LiteralPath $Path -PathType Leaf) -and
        ((Get-Item -LiteralPath $Path).Length -eq $Expected.Bytes) -and
        ((Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash -eq $Expected.Sha256)
}

$appDirectory = Join-Path $env:LOCALAPPDATA 'FrameFlow'
$runtimeDirectory = Join-Path $appDirectory 'genre-runtime'
$runtimePython = Join-Path $runtimeDirectory 'Scripts/python.exe'
$modelDirectory = Join-Path $appDirectory 'models/tinyclip'
$packageLock = Join-Path $PSScriptRoot 'genre-runtime-windows-x64-cp313.txt'
$expectedRuntime = (Get-FileHash -LiteralPath $packageLock -Algorithm SHA256).Hash
$runtimeMarker = Join-Path $runtimeDirectory 'frameflow-package-lock.sha256'
$checkRuntime = @'
from importlib import metadata
from pathlib import Path
import sys
from urllib.parse import unquote, urlparse

import torch, torchvision, transformers, PIL, sentencepiece, google.protobuf

for line in Path(sys.argv[1]).read_text(encoding='ascii').splitlines():
    if line and not line.startswith('#'):
        name, _, url, _ = line.split()
        wheel = Path(unquote(urlparse(url).path)).name
        expected = wheel.split('-')[1]
        actual = metadata.version(name)
        if actual != expected:
            sys.exit(f'{name}: expected {expected}, found {actual}')
'@

New-Item -ItemType Directory -Path $appDirectory -Force | Out-Null
$installLock = [System.IO.File]::Open(
    (Join-Path $appDirectory 'genre-setup.lock'),
    [System.IO.FileMode]::OpenOrCreate,
    [System.IO.FileAccess]::ReadWrite,
    [System.IO.FileShare]::None
)
try {
    $runtimeReady = $false
    if ((Test-Path -LiteralPath $runtimePython -PathType Leaf) -and
        (Test-Path -LiteralPath $runtimeMarker -PathType Leaf) -and
        ((Get-Content -LiteralPath $runtimeMarker -Raw).Trim() -eq $expectedRuntime)) {
        & $runtimePython -B -I -c $checkRuntime $packageLock
        $runtimeReady = $LASTEXITCODE -eq 0
    }
    if ($runtimeReady) {
        Write-Host 'Verified Python runtime already installed.'
    } else {
        & $basePython -B -I -m venv $runtimeDirectory
        if ($LASTEXITCODE -ne 0) { throw 'Could not create the FrameFlow Python environment.' }
        & $runtimePython -B -I -m pip --isolated install --no-index --no-deps --require-hashes --force-reinstall --disable-pip-version-check --only-binary=:all: -r $packageLock
        if ($LASTEXITCODE -ne 0) { throw 'Could not install the verified Python packages.' }
        & $runtimePython -B -I -m pip --isolated check
        if ($LASTEXITCODE -ne 0) { throw 'The installed Python packages have incompatible dependencies.' }
        & $runtimePython -B -I -c $checkRuntime $packageLock
        if ($LASTEXITCODE -ne 0) { throw 'The installed Python packages could not be imported.' }
        Set-Content -LiteralPath $runtimeMarker -Value $expectedRuntime -Encoding ascii
    }

    New-Item -ItemType Directory -Path $modelDirectory -Force | Out-Null
    foreach ($name in $modelFiles.Keys) {
        $target = Join-Path $modelDirectory $name
        $expected = $modelFiles[$name]
        if (Test-VerifiedFile $target $expected) {
            Write-Host "Reusing verified $name."
            continue
        }
        $pending = Join-Path $modelDirectory ".$name.$([Guid]::NewGuid()).partial"
        try {
            if ($ExistingModelDirectory -and (Test-Path -LiteralPath (Join-Path $ExistingModelDirectory $name) -PathType Leaf)) {
                Copy-Item -LiteralPath (Join-Path $ExistingModelDirectory $name) -Destination $pending
                if (-not (Test-VerifiedFile $pending $expected)) {
                    Remove-Item -LiteralPath $pending
                }
            }
            if (-not (Test-Path -LiteralPath $pending -PathType Leaf)) {
                $curl = (Get-Command -Name curl.exe -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
                & $curl --fail --silent --show-error --location --retry 2 --proto '=https' --proto-redir '=https' --max-filesize $expected.Bytes --output $pending "$modelSource/$name"
                if ($LASTEXITCODE -ne 0) { throw "Could not download $name." }
            }
            if (-not (Test-VerifiedFile $pending $expected)) { throw "Size or SHA-256 mismatch for $name." }
            if (Test-Path -LiteralPath $target -PathType Leaf) {
                [System.IO.File]::Replace($pending, $target, [NullString]::Value)
            } else {
                [System.IO.File]::Move($pending, $target)
            }
            Write-Host "Installed verified $name."
        } finally {
            if (Test-Path -LiteralPath $pending -PathType Leaf) { Remove-Item -LiteralPath $pending }
        }
    }
    Write-Host 'FrameFlow local video genre analysis is ready.'
} finally {
    $installLock.Dispose()
}
