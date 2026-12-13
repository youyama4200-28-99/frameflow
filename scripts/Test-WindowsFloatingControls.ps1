<#
.SYNOPSIS
Run the packaged desktop UI in a fresh profile on an interactive Windows desktop.
Use -WithVideo for the silent FFmpeg fixture, mpv drag and fullscreen checks.
Use -TwoScreens for four-color playback and white-line checks on both displays.
#>
[CmdletBinding()]
param(
    [string]$JavaHome = $env:JAVA_HOME,
    [string]$AppDirectory,
    [switch]$WithVideo,
    [switch]$CheckDragStreaks,
    [switch]$TwoScreens,
    [ValidateSet('1', '1.25', '1.5')][string]$UiScale
)
$ErrorActionPreference = 'Stop'
if ($env:OS -ne 'Windows_NT') { throw 'An interactive Windows desktop is required.' }
$root = Split-Path -Parent $PSScriptRoot
if (!$JavaHome) { $JavaHome = Join-Path $env:ProgramFiles 'Android\Android Studio\jbr' }
$java = (Resolve-Path -LiteralPath (Join-Path $JavaHome 'bin\java.exe')).Path
$javac = (Resolve-Path -LiteralPath (Join-Path $JavaHome 'bin\javac.exe')).Path
if (!$AppDirectory) {
    $version = (Select-String -LiteralPath "$root\composeApp\build.gradle.kts" -Pattern 'packageVersion\s*=\s*"([\d.]+)"').Matches[0].Groups[1].Value
    $AppDirectory = "$root\composeApp\build\compose-internal-$version\main\app\SMB Video Library"
}
$app = (Resolve-Path -LiteralPath (Join-Path $AppDirectory 'app')).Path
$mpv = (Resolve-Path -LiteralPath "$app\resources\mpv\mpv.exe").Path
$work = Join-Path "$root\composeApp\build\verification" ("controls-" + [guid]::NewGuid())
$profilePath = Join-Path $work 'home'
$originalBackend = $env:FRAMEFLOW_PLAYER_BACKEND
$originalMpv = $env:FRAMEFLOW_MPV_PATH
Push-Location -LiteralPath $root
try {
    New-Item -ItemType Directory -Path $profilePath -Force | Out-Null
    & $javac -proc:none -encoding UTF-8 -classpath "$app\*" -d $work "$PSScriptRoot\WindowsFloatingControlsProbe.java" "$PSScriptRoot\WindowsTrackMenuProbe.java"
    if ($LASTEXITCODE) { throw 'Probe compilation failed.' }
    $options = @("-Duser.home=$profilePath", "-Dcompose.application.resources.dir=$app\resources",
        "-Dskiko.library.path=$app", '-Dcompose.layers.type=WINDOW', '-Dcompose.application.configure.swing.globals=true',
        '-Dframeflow.internalBundle=true', '-Dfile.encoding=UTF-8', '-Djna.encoding=UTF-8',
        '-classpath', "$work;$app\*")
    $env:FRAMEFLOW_PLAYER_BACKEND = 'mpv'
    $env:FRAMEFLOW_MPV_PATH = $mpv
    & $java @options WindowsTrackMenuProbe $work --library-only | Tee-Object -Variable menuOutput | Out-Host
    if ($LASTEXITCODE -ne 0 -or $menuOutput -cnotcontains 'WINDOWS_LIBRARY_MENU_OK') {
        throw "Library menu check failed (exit $LASTEXITCODE)."
    }
    if ($UiScale) { $options += "-Dsun.java2d.uiScale=$UiScale" }
    if ($TwoScreens) { $options += '-Dframeflow.twoScreens=true' }
    if ($CheckDragStreaks -or $TwoScreens) { $options += '-Dframeflow.checkDragStreaks=true' }
    $options += 'WindowsFloatingControlsProbe'
    if ($WithVideo -or $CheckDragStreaks -or $TwoScreens) {
        $fixture = if ($TwoScreens) {
            'color=c=black:s=320x180:r=10,drawbox=x=0:y=0:w=160:h=90:color=red:t=fill,drawbox=x=160:y=0:w=160:h=90:color=lime:t=fill,drawbox=x=0:y=90:w=160:h=90:color=blue:t=fill,drawbox=x=160:y=90:w=160:h=90:color=yellow:t=fill'
        } elseif ($CheckDragStreaks) { 'color=c=lime:s=320x180:r=24' } else { 'testsrc2=size=320x180:rate=10' }
        & ffmpeg.exe -nostdin -loglevel error -f lavfi -i $fixture -t 90 -an -c:v mpeg4 "$work\silent.mp4"
        if ($LASTEXITCODE) { throw 'Synthetic video creation failed.' }
        $options += '--video'
    }
    & $java @options | Tee-Object -Variable output | Out-Host
    if ($LASTEXITCODE -ne 0 -or $output -cnotcontains 'WINDOWS_FLOATING_CONTROLS_OK') {
        throw "Window probe failed or exited before the close assertion (exit $LASTEXITCODE)."
    }
} finally {
    $env:FRAMEFLOW_PLAYER_BACKEND = $originalBackend
    $env:FRAMEFLOW_MPV_PATH = $originalMpv
    Pop-Location
    if ((Test-Path -LiteralPath $work) -and (Resolve-Path -LiteralPath $work).Path -eq $work) {
        Remove-Item -LiteralPath $work -Recurse -Force
    }
}
