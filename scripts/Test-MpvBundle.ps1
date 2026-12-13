param([string]$BundleDirectory = (Join-Path $PSScriptRoot '../composeApp/src/desktopMain/appResources/common/mpv'), [switch]$AllowInternalTest)
$ErrorActionPreference = 'Stop'
if (-not (Test-Path -LiteralPath $BundleDirectory)) { 'MPV_BUNDLE EXTERNAL_ONLY'; return }
$taskDirectory = Get-Item -LiteralPath $BundleDirectory
if (-not $taskDirectory.PSIsContainer -or ($taskDirectory.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
    throw 'Bundle must be a regular directory, not a link.'
}
$taskFiles = @(Get-ChildItem -LiteralPath $taskDirectory.FullName -Force)
if (@($taskFiles | Where-Object { $_.PSIsContainer -or ($_.Attributes -band [IO.FileAttributes]::ReparsePoint) }).Count) {
    throw 'Bundle must contain regular files only.'
}
if (@($taskFiles | Where-Object { $_.Name -ne 'README.txt' }).Count -eq 0) {
    'MPV_BUNDLE EXTERNAL_ONLY'; return
}
$taskManifestPath = Join-Path $taskDirectory.FullName 'MANIFEST.json'
if (-not (Test-Path -LiteralPath $taskManifestPath -PathType Leaf)) { throw 'Reviewed bundle MANIFEST.json is required.' }
$taskManifest = Get-Content -LiteralPath $taskManifestPath -Raw -Encoding UTF8 | ConvertFrom-Json
if ($taskManifest.schemaVersion -ne 1) { throw 'Unsupported bundle manifest schema.' }
foreach ($taskField in @('version','originUrl','sourceRevision','reviewedBy','reviewedAt','evidence')) {
    if ([string]::IsNullOrWhiteSpace($taskManifest.$taskField)) { throw "Missing review field: $taskField" }
}
if ($taskManifest.originUrl -notmatch '^https://\S+$') { throw 'Use an HTTPS distribution origin.' }
foreach ($taskCheck in @('licenseAndSources','securityScan','playback')) {
    if ($AllowInternalTest -and $taskManifest.profile -eq 'internal-test') { continue }
    if ($taskManifest.checks.$taskCheck -isnot [bool] -or $taskManifest.checks.$taskCheck -ne $true) {
        throw "Review has not passed: $taskCheck"
    }
}
$taskNames = @{}
foreach ($taskFile in @($taskManifest.files)) {
    $taskName = [string]$taskFile.name
    # Flat files only: reject traversal, alternate streams, links and ambiguous names.
    if ($taskName -notmatch '^[A-Za-z0-9][A-Za-z0-9._+-]*$' -or $taskName -match '\.$' -or
        $taskName -ieq 'MANIFEST.json' -or $taskNames.ContainsKey($taskName)) { throw 'Invalid or duplicate bundle filename.' }
    $taskNames[$taskName] = $true
    if ($taskFile.sha256 -notmatch '^[a-fA-F0-9]{64}$') { throw "Invalid SHA256: $taskName" }
    $taskPath = Join-Path $taskDirectory.FullName $taskName
    if (-not (Test-Path -LiteralPath $taskPath -PathType Leaf)) { throw "Missing bundle file: $taskName" }
    $taskStream = [IO.File]::OpenRead($taskPath)
    $taskSha = [Security.Cryptography.SHA256]::Create()
    try { $taskActualHash = [BitConverter]::ToString($taskSha.ComputeHash($taskStream)).Replace('-', '') }
    finally { $taskStream.Dispose(); $taskSha.Dispose() }
    if ($taskActualHash -ine $taskFile.sha256) { throw "Bundle hash mismatch: $taskName" }
}
foreach ($taskRequired in @('mpv.exe','LICENSE.txt','SOURCE.txt')) {
    if (-not $taskNames.ContainsKey($taskRequired)) { throw "Required reviewed file missing: $taskRequired" }
    if ((Get-Item -LiteralPath (Join-Path $taskDirectory.FullName $taskRequired)).Length -eq 0) { throw "Empty bundle file: $taskRequired" }
}
foreach ($taskFile in $taskFiles) {
    if ($taskFile.Name -notin @('README.txt','MANIFEST.json') -and -not $taskNames.ContainsKey($taskFile.Name)) {
        throw "Unreviewed bundle file: $($taskFile.Name)"
    }
}
if ($AllowInternalTest -and $taskManifest.profile -eq 'internal-test') { 'MPV_BUNDLE INTERNAL_TEST_HASHES_OK_NOT_RELEASE_APPROVED' }
else { 'MPV_BUNDLE REVIEW_RECORD_AND_HASHES_OK' }
