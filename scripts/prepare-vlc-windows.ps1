# Prepare the pinned VideoLAN x64 runtime for a Windows MSI build.
$ErrorActionPreference = 'Stop'
$Root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$Version = '3.0.24'
$ExpectedHash = 'fcf30850371ad10c9373cc4f0f4501e7dee49e3e9ae9f20c72fb2661a1ca6323'
$Build = Join-Path $Root 'desktop/build/vlc-download'
$Archive = Join-Path $Build "vlc-$Version-win64.zip"
$Destination = Join-Path $Root 'desktop/build/vlc-resources/windows-x64/vlc'
New-Item -ItemType Directory -Force $Build | Out-Null
if (!(Test-Path $Archive)) {
    Invoke-WebRequest "https://download.videolan.org/pub/videolan/vlc/$Version/win64/vlc-$Version-win64.zip" -OutFile $Archive
}
if ((Get-FileHash $Archive -Algorithm SHA256).Hash.ToLowerInvariant() -ne $ExpectedHash) {
    throw 'The VLC archive checksum does not match the pinned release.'
}
$Extracted = Join-Path $Build "vlc-$Version"
if (!(Test-Path $Extracted)) { Expand-Archive -Path $Archive -DestinationPath $Build }
if (!(Test-Path (Join-Path $Extracted 'libvlc.dll'))) { throw 'VLC archive layout is unexpected.' }
if (Test-Path $Destination) { Remove-Item -Recurse -Force $Destination }
New-Item -ItemType Directory -Force $Destination | Out-Null
Get-ChildItem $Extracted -File -Filter '*.dll' | Copy-Item -Destination $Destination
foreach ($Name in @('plugins', 'hrtfs', 'lua', 'COPYING.txt', 'AUTHORS.txt')) {
    $Item = Join-Path $Extracted $Name
    if (Test-Path $Item) { Copy-Item -Recurse -Force $Item $Destination }
}
Write-Output "VLC runtime prepared at $Destination"
