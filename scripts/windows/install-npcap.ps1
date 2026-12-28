# Downloads the Npcap installer from npcap.com and starts it. Npcap is needed for live capture only.

$ErrorActionPreference = 'Stop'
$version = '1.88'
$url = "https://npcap.com/dist/npcap-$version.exe"

if (Get-Service -Name npcap -ErrorAction SilentlyContinue) {
    Write-Host 'Npcap is already installed.'
    exit 0
}

$installer = Join-Path $env:TEMP "npcap-$version.exe"
try {
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
    Invoke-WebRequest -Uri $url -OutFile $installer -UseBasicParsing
} catch {
    Write-Host 'Could not download Npcap. Check the internet connection, or get it from https://npcap.com'
    exit 1
}

$signature = Get-AuthenticodeSignature $installer
if ($signature.Status -ne 'Valid' -or $signature.SignerCertificate.Subject -notmatch 'Nmap Software|Insecure') {
    Remove-Item $installer
    Write-Host 'The downloaded file is not signed by the Npcap publisher, so it was not run.'
    exit 1
}

try {
    Start-Process -FilePath $installer -Wait
} catch {
    Write-Host 'The Npcap installer was not started.'
    exit 1
}
Write-Host 'Done. Restart NetPackSys to see your network adapters.'
