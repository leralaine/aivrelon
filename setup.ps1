# Fetches JDK 25 and Scala CLI into .tools when this computer has none, then runs build.cmd.
param([switch]$ToolsOnly)
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$root = $PSScriptRoot
$tools = Join-Path $root '.tools'
New-Item -ItemType Directory -Force $tools | Out-Null

# Nothing that does not match its checksum is used.
function Fetch($address, $file, $sha256) {
    Invoke-WebRequest -UseBasicParsing $address -OutFile $file
    if ((Get-FileHash $file -Algorithm SHA256).Hash -ne $sha256) { Remove-Item $file; throw "The checksum of $address does not match. Nothing was installed." }
}
function IsJdk25($folder) {
    if (-not $folder -or -not (Test-Path (Join-Path $folder 'bin\jpackage.exe'))) { return $false }
    $release = Join-Path $folder 'release'
    return (Test-Path $release) -and [bool](Select-String -Path $release -Pattern '^JAVA_VERSION="25' -Quiet)
}

$jdk = Join-Path $tools 'jdk25'
if (IsJdk25 $jdk) { Write-Host 'JDK 25: already in .tools' }
elseif (IsJdk25 $env:JAVA_HOME) { $jdk = $env:JAVA_HOME; Write-Host 'JDK 25: already on this computer' }
else {
    Write-Host 'JDK 25: downloading Temurin from adoptium.net'
    $package = (Invoke-RestMethod 'https://api.adoptium.net/v3/assets/latest/25/hotspot?architecture=x64&image_type=jdk&os=windows&vendor=eclipse')[0].binary.package
    $zip = Join-Path $tools 'jdk.zip'
    Fetch $package.link $zip $package.checksum
    $unpacked = Join-Path $tools 'jdk-unpacked'
    if (Test-Path $unpacked) { Remove-Item -Recurse -Force $unpacked }
    Expand-Archive $zip $unpacked
    if (Test-Path $jdk) { Remove-Item -Recurse -Force $jdk }
    Move-Item (Get-ChildItem $unpacked -Directory | Select-Object -First 1).FullName $jdk
    Remove-Item -Recurse -Force $unpacked, $zip
}

if (Test-Path (Join-Path $tools 'scala-cli.exe')) { Write-Host 'Scala CLI: already in .tools' }
elseif (Get-Command scala-cli -ErrorAction SilentlyContinue) { Write-Host 'Scala CLI: already on this computer' }
else {
    Write-Host 'Scala CLI: downloading 1.20.0 from github.com/VirtusLab/scala-cli'
    $zip = Join-Path $tools 'scala-cli.zip'
    Fetch 'https://github.com/VirtusLab/scala-cli/releases/download/v1.20.0/scala-cli-x86_64-pc-win32.zip' $zip 'f436105a56e5ba110b39a6963fe4923f20a150bad80c6d057aa2e2fe38764b5c'
    Expand-Archive -Force $zip $tools
    Remove-Item $zip
}

$env:JAVA_HOME = $jdk
$env:PATH = "$tools;$jdk\bin;$env:PATH"
if ($ToolsOnly) { Write-Host 'Tools are ready.'; exit 0 }
& cmd /c (Join-Path $root 'build.cmd')
exit $LASTEXITCODE
