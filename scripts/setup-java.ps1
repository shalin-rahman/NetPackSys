# Sets JAVA_HOME and updates PATH for the current PowerShell session.
# It tries common Windows JDK 25 locations; override with -JdkPath if needed.

param(
    [string]$JdkPath
)

function Set-Java {
    param([string]$PathCandidate)
    if (-not (Test-Path $PathCandidate)) { return $false }
    $env:JAVA_HOME = $PathCandidate
    $env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
    Write-Host "JAVA_HOME set to $env:JAVA_HOME"
    return $true
}

if ($JdkPath) {
    if (-not (Set-Java -PathCandidate $JdkPath)) {
        Write-Error "Provided path not found: $JdkPath"
        exit 1
    }
} else {
    # Installers name the folder with the full version (jdk-25.0.5.1-hotspot), so match by prefix.
    $roots = @(
        "C:\Program Files\Java",
        "C:\Program Files\Eclipse Adoptium",
        "C:\Program Files\Microsoft",
        "C:\Program Files\Amazon Corretto",
        (Join-Path $env:LOCALAPPDATA "Programs\Eclipse Adoptium")
    )
    $candidates = @($roots | Where-Object { Test-Path $_ } | ForEach-Object {
        Get-ChildItem -Path $_ -Directory |
            Where-Object { $_.Name -match '^jdk-?25(\D|$)' } |
            Sort-Object Name -Descending |
            Select-Object -ExpandProperty FullName
    })
    $set = $false
    foreach ($c in $candidates) {
        if (Set-Java -PathCandidate $c) { $set = $true; break }
    }
    if (-not $set) {
        Write-Warning "Could not auto-detect JDK 25. Provide a path: .\\scripts\\setup-java.ps1 -JdkPath 'C:\\path\\to\\jdk-25'"
        exit 1
    }
}

java -version
mvn -v

