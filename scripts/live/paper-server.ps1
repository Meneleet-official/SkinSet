# Starts a live Paper 26.3 server with the SkinSet plugin in run-paper\ (online-mode=true). Run it yourself.
# Usage:  powershell -File scripts\live\paper-server.ps1 [-Mc 26.3] [-Port 25565] [-Memory 2G]
param(
    [string]$Mc = '26.3',
    [int]$Port = 25565,
    [string]$Memory = '2G'
)
$ErrorActionPreference = 'Stop'
$root = Resolve-Path (Join-Path $PSScriptRoot '..\..')
$dir = Join-Path $root 'run-paper'
New-Item -ItemType Directory -Force (Join-Path $dir 'plugins') | Out-Null

# Paper download API v3: latest build of the version
$api = "https://fill.papermc.io/v3/projects/paper/versions/$Mc/builds/latest"
$build = Invoke-RestMethod -Uri $api -Headers @{ 'User-Agent' = 'skinset-live-script' }
$dl = $build.downloads.'server:default'
if (-not $dl) { throw "No Paper download for $Mc at $api" }
$jar = Join-Path $dir 'paper.jar'
if (-not (Test-Path $jar)) {
    Write-Host "Downloading $($dl.name) ($($dl.size) bytes) ..."
    Invoke-WebRequest -Uri $dl.url -OutFile $jar
}
$sum = (Get-FileHash $jar -Algorithm SHA256).Hash.ToLower()
if ($sum -ne $dl.checksums.sha256) {
    Write-Warning "paper.jar differs from the latest build ($($dl.name)); delete $jar to download it again."
}

# the plugin jar built by ./gradlew build
$plugin = Get-ChildItem (Join-Path $root 'paper\build\libs') -Filter 'skinset-paper-*.jar' |
    Where-Object { $_.Name -match '[0-9]\.jar$' } | Sort-Object LastWriteTime -Descending | Select-Object -First 1
if (-not $plugin) { throw 'Build first: ./gradlew build' }
Copy-Item $plugin.FullName (Join-Path $dir 'plugins\skinset-paper.jar') -Force

# By running this script you accept the Minecraft EULA (https://aka.ms/MinecraftEULA).
Set-Content (Join-Path $dir 'eula.txt') 'eula=true' -Encoding ascii
$props = Join-Path $dir 'server.properties'
if (-not (Test-Path $props)) {
    Set-Content $props "online-mode=true`nserver-ip=127.0.0.1`nserver-port=$Port`nmotd=SkinSet live test" -Encoding ascii
} else {
    (Get-Content $props) -replace '^online-mode=.*', 'online-mode=true' | Set-Content $props -Encoding ascii
}

Push-Location $dir
try { java "-Xmx$Memory" -jar paper.jar --nogui } finally { Pop-Location }
