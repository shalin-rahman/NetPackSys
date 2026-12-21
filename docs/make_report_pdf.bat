@echo off
rem Rebuilds the NetPackSys report PDF with your details filled in.
rem 1. Edit report_info.txt (name, roll, supervisor, date ...).
rem 2. Double-click this file.
rem The master NetPackSys_Project_Report.docx is not changed.
setlocal
cd /d "%~dp0"
echo Building the report, please wait...
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0make_report_pdf.ps1"
if errorlevel 1 (
  echo.
  echo Build failed.
) else (
  echo.
  echo Done. Open NetPackSys_Project_Report_final.pdf
)
pause
