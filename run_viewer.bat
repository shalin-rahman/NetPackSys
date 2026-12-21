@echo off
rem Starts the NetPackSys viewer (ui-fx), closing any earlier viewer first.
rem   run_viewer.bat             close earlier viewers, build the core (tests skipped), start the viewer
rem   run_viewer.bat --no-build  skip the core build (use when only ui-fx changed, or nothing did)
rem Live capture needs Administrator + Npcap: use ui-fx\run_admin.ps1 for that. Simulation Mode and
rem Tools -> Network Monitor work without it.
setlocal
set "ROOT=%~dp0"
set "UI_DIR=%ROOT%ui-fx"

where java >nul 2>nul || (echo Cannot start: java not found on PATH. Install a JDK 21+ and add it to PATH. & pause & exit /b 1)
where mvn >nul 2>nul || (echo Cannot start: mvn not found on PATH. Install Maven and add it to PATH. & pause & exit /b 1)

echo Closing earlier NetPackSys viewers...
rem Only java processes whose command line is the viewer (main class PacketLogViewer) or Maven's javafx:run in
rem ui-fx are touched. The viewer gets a normal close first (so it can stop the monitor and close its databases),
rem then a forced stop after 5 seconds.
powershell -NoProfile -ExecutionPolicy Bypass -Command ^
  "$ui = [regex]::Escape('%UI_DIR%');" ^
  "$all = Get-CimInstance Win32_Process | Where-Object { $_.Name -match '^javaw?\.exe$' -and $_.CommandLine };" ^
  "$viewers = @($all | Where-Object { $_.CommandLine -match '\bPacketLogViewer\b' });" ^
  "$mavens = @($all | Where-Object { $_.CommandLine -match 'javafx:run' -and $_.CommandLine -match $ui });" ^
  "if (-not ($viewers + $mavens)) { Write-Host ' None running.'; exit 0 }" ^
  "foreach ($v in $viewers) { $p = Get-Process -Id $v.ProcessId -ErrorAction SilentlyContinue; if (-not $p) { continue };" ^
  "  Write-Host (' Closing viewer (PID ' + $p.Id + ')...'); [void]$p.CloseMainWindow();" ^
  "  if (-not $p.WaitForExit(5000)) { try { Stop-Process -Id $p.Id -Force -ErrorAction Stop } catch { Write-Host (' Could not stop PID ' + $p.Id + ' (started as Administrator?). Close it by hand.') } } }" ^
  "foreach ($m in $mavens) { $p = Get-Process -Id $m.ProcessId -ErrorAction SilentlyContinue; if (-not $p) { continue };" ^
  "  if (-not $p.WaitForExit(3000)) { try { Stop-Process -Id $p.Id -Force -ErrorAction Stop; Write-Host (' Stopped leftover Maven launcher (PID ' + $p.Id + ').') } catch { Write-Host (' Could not stop Maven PID ' + $p.Id + '. Close it by hand.') } } }"

if /i "%~1"=="--no-build" goto run
echo Building the core (mvn install, tests skipped)...
cd /d "%ROOT%"
call mvn -q install -DskipTests || (echo Core build failed; see the Maven output above. & pause & exit /b 1)

:run
echo Starting the NetPackSys viewer...
cd /d "%UI_DIR%"
call mvn -q javafx:run
echo Viewer closed.
endlocal
