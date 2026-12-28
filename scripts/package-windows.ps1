# Builds dist\NetPackSys-<Version>-windows-x64.zip: the viewer, the command line and a bundled Java runtime.
# Build the core first (mvn install at the repo root) and the viewer (mvn package in ui-fx).
# Needs JDK 25 (jpackage) and Maven on PATH.

param(
    [ValidatePattern('^\d+\.\d+\.\d+$')]
    [string]$Version = '1.1.0'
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$dist = Join-Path $root 'dist'
$libs = Join-Path $dist 'input'
$modules = Join-Path $dist 'javafx'

function Assert-Success {
    param([string]$Step)
    if ($LASTEXITCODE -ne 0) { throw "$Step failed (exit code $LASTEXITCODE)." }
}

if (Test-Path $dist) { Remove-Item -Recurse -Force $dist }
New-Item -ItemType Directory -Path $libs, $modules | Out-Null

Push-Location (Join-Path $root 'ui-fx')
try {
    mvn -B -q dependency:copy-dependencies "-DincludeScope=runtime" "-DoutputDirectory=$libs"
    Assert-Success 'Copying the libraries'
} finally {
    Pop-Location
}
Copy-Item (Join-Path $root 'ui-fx\target\packet-log-viewer-1.0.jar') $libs

# JavaFX goes into the bundled runtime; only its Windows jars hold the classes.
Move-Item (Join-Path $libs 'javafx-*-win.jar') $modules
Remove-Item (Join-Path $libs 'javafx-*.jar')

$cli = Join-Path $dist 'cli.properties'
Set-Content -Path $cli -Encoding ascii -Value @(
    'main-jar=NetPackSys-1.0-SNAPSHOT.jar'
    'main-class=core.PacketAnalyzer'
    'win-console=true'
)

# jlink first: jpackage's own module scan warns on JDKs that ship without a jmods folder.
$runtime = Join-Path $dist 'runtime'
jlink --module-path $modules `
    --add-modules 'java.se,jdk.unsupported,jdk.charsets,jdk.zipfs,javafx.controls,javafx.graphics' `
    --strip-native-commands --strip-debug --no-man-pages --no-header-files --output $runtime
Assert-Success 'jlink'

jpackage --type app-image --name NetPackSys --app-version $Version --vendor 'NetPackSys' `
    --input $libs --dest $dist `
    --main-jar packet-log-viewer-1.0.jar --main-class PacketLogViewer `
    --add-launcher "NetPackSys-cli=$cli" `
    --runtime-image $runtime `
    --java-options '--enable-native-access=javafx.graphics,ALL-UNNAMED' `
    --java-options '--sun-misc-unsafe-memory-access=allow'
Assert-Success 'jpackage'

$app = Join-Path $dist 'NetPackSys'
Copy-Item (Join-Path $PSScriptRoot 'windows\*') $app
Copy-Item (Join-Path $root 'LICENSE'), (Join-Path $root 'llm.properties.example') $app

$zip = Join-Path $dist "NetPackSys-$Version-windows-x64.zip"
Compress-Archive -Path $app -DestinationPath $zip
Write-Host "Package written to $zip"
