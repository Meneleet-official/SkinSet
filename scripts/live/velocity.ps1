# Starts a Velocity proxy and two Paper backends in run-velocity\ (proxy 25565, backends 25581 and 25582).
# Run it yourself. Each server opens in its own PowerShell window. Players join the proxy on localhost:25565.
# Usage:  powershell -File scripts\live\velocity.ps1 [-Mc 26.3]
param([string]$Mc = '26.3')
$ErrorActionPreference = 'Stop'
$root = Resolve-Path (Join-Path $PSScriptRoot '..\..')
$base = Join-Path $root 'run-velocity'
$ua = @{ 'User-Agent' = 'skinset-live-script' }

function Get-Artifact($project, $version, $target) {
    if (Test-Path $target) { return }
    $b = Invoke-RestMethod -Uri "https://fill.papermc.io/v3/projects/$project/versions/$version/builds/latest" -Headers $ua
    $d = $b.downloads.'server:default'
    if (-not $d) { throw "No $project download for $version" }
    Invoke-WebRequest -Uri $d.url -OutFile $target
    if ((Get-FileHash $target -Algorithm SHA256).Hash.ToLower() -ne $d.checksums.sha256) {
        Remove-Item $target
        throw "$project checksum mismatch"
    }
}
function Newest($dir, $prefix) {
    Get-ChildItem $dir -Filter "$prefix-*.jar" | Where-Object { $_.Name -match '[0-9]\.jar$' } |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
}

$proxy = Join-Path $base 'proxy'
New-Item -ItemType Directory -Force (Join-Path $proxy 'plugins') | Out-Null
# newest release (not -SNAPSHOT) of the newest Velocity line
$vlist = Invoke-RestMethod -Uri 'https://fill.papermc.io/v3/projects/velocity' -Headers $ua
$vver = @($vlist.versions.PSObject.Properties | Select-Object -First 1).Value | Where-Object { $_ -notmatch 'SNAPSHOT' } | Select-Object -First 1
Get-Artifact 'velocity' $vver (Join-Path $proxy 'velocity.jar')

$vp = Newest (Join-Path $root 'velocity\build\libs') 'skinset-velocity'
$pp = Newest (Join-Path $root 'paper\build\libs') 'skinset-paper'
if (-not $vp -or -not $pp) { throw 'Build first: ./gradlew build' }
Copy-Item $vp.FullName (Join-Path $proxy 'plugins\skinset-velocity.jar') -Force

# two backends; Velocity modern forwarding needs a shared secret
$secret = [guid]::NewGuid().ToString('N')
Set-Content (Join-Path $proxy 'forwarding.secret') $secret -Encoding ascii -NoNewline
foreach ($n in 1, 2) {
    $dir = Join-Path $base "paper$n"
    New-Item -ItemType Directory -Force (Join-Path $dir 'plugins'), (Join-Path $dir 'config') | Out-Null
    Get-Artifact 'paper' $Mc (Join-Path $dir 'paper.jar')
    Copy-Item $pp.FullName (Join-Path $dir 'plugins\skinset-paper.jar') -Force
    # By running this script you accept the Minecraft EULA (https://aka.ms/MinecraftEULA).
    Set-Content (Join-Path $dir 'eula.txt') 'eula=true' -Encoding ascii
    Set-Content (Join-Path $dir 'server.properties') "online-mode=false`nserver-ip=127.0.0.1`nserver-port=$(25580 + $n)" -Encoding ascii
    Set-Content (Join-Path $dir 'config\paper-global.yml') "proxies:`n  velocity:`n    enabled: true`n    online-mode: true`n    secret: '$secret'" -Encoding ascii
}

Write-Host @'
Proxy settings: on the first run velocity.toml appears. Stop the proxy, then in velocity.toml set
  [servers]  lobby = "127.0.0.1:25581"   second = "127.0.0.1:25582"   try = ["lobby"]
  player-info-forwarding-mode = "modern"
and start the proxy again. Move between backends with /server second and /server lobby.
'@
foreach ($n in 1, 2) {
    Start-Process powershell -ArgumentList "-NoExit -Command `"cd '$base\paper$n'; java -Xmx1G -jar paper.jar --nogui`""
}
Start-Process powershell -ArgumentList "-NoExit -Command `"cd '$proxy'; java -Xmx512M -jar velocity.jar`""
