# Self-elevate to Administrator
if (!([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole] "Administrator")) {
    Write-Host "Elevating to Administrator..."
    Start-Process powershell.exe -Verb RunAs -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$PSCommandPath`""
    exit
}

# Use the JDK and Maven on PATH (Machine + User; an elevated shell can start with a stale PATH). No user-specific paths.
$env:Path = [Environment]::GetEnvironmentVariable('Path', 'Machine') + ';' + [Environment]::GetEnvironmentVariable('Path', 'User')
$missing = @('java', 'mvn') | Where-Object { -not (Get-Command $_ -ErrorAction SilentlyContinue) }
if ($missing) {
    Write-Host "Cannot start: $($missing -join ' and ') not found on PATH; install a JDK 21+ and Maven and add them to PATH."
    Write-Host "Press any key to exit..."
    $null = $host.UI.RawUI.ReadKey("NoEcho,IncludeKeyDown")
    exit 1
}

# Navigate to script directory
Set-Location "$PSScriptRoot"

Write-Host "Starting NetPackSys UI as Administrator..."
Write-Host "Please check the GUI window."

mvn clean javafx:run

Write-Host "Application closed. Press any key to exit..."
$host.UI.RawUI.ReadKey("NoEcho,IncludeKeyDown")
