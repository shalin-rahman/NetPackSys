# Fills the placeholders of the NetPackSys report and rebuilds the .docx and .pdf.
# Called by make_report_pdf.bat. Needs Microsoft Word.
param(
  [string]$Info   = (Join-Path $PSScriptRoot 'report_info.txt'),
  [string]$Src    = (Join-Path $PSScriptRoot 'NetPackSys_Project_Report.docx'),
  [string]$OutDoc = (Join-Path $PSScriptRoot 'NetPackSys_Project_Report_final.docx'),
  [string]$OutPdf = (Join-Path $PSScriptRoot 'NetPackSys_Project_Report_final.pdf')
)
$ErrorActionPreference = 'Stop'
if (-not (Test-Path $Src))  { Write-Host "Cannot find the master report: $Src"; exit 1 }
if (-not (Test-Path $Info)) { Write-Host "Cannot find the details file: $Info"; exit 1 }

# read key=value lines
$v = @{}
foreach ($line in (Get-Content -Encoding UTF8 $Info)) {
  $t = $line.Trim()
  if ($t -eq '' -or $t.StartsWith('#')) { continue }
  $i = $t.IndexOf('=')
  if ($i -lt 1) { continue }
  $v[$t.Substring(0,$i).Trim()] = $t.Substring($i+1).Trim()
}
$map = [ordered]@{
  'AUTHOR_NAME'            = '[TBD: Author name]'
  'ROLL'                   = '[TBD: Roll]'
  'YEAR'                   = '[TBD: Year]'
  'DATE'                   = '[TBD: Date]'
  'SUPERVISOR_NAME'        = '[TBD: Supervisor name]'
  'SUPERVISOR_DESIGNATION' = '[TBD: Designation]'
  'INSTITUTION'            = '[TBD: Institution]'
  'EXTRA_ACK'              = '[TBD: add any other names you want to thank]'
}

$word = $null; $doc = $null
try {
  $word = New-Object -ComObject Word.Application
  $word.Visible = $false; $word.DisplayAlerts = 0
  $doc = $word.Documents.Open($Src)

  foreach ($key in $map.Keys) {
    $val = $v[$key]
    if ([string]::IsNullOrWhiteSpace($val)) { Write-Host ("Skipped   {0} (empty)" -f $key); continue }
    if ($val.Length -gt 250) { $val = $val.Substring(0,250) }
    $r = $doc.Content
    $f = $r.Find
    $f.ClearFormatting(); $f.Replacement.ClearFormatting()
    $null = $f.Execute($map[$key], $true, $false, $false, $false, $false, $true, 0, $false, $val, 2)
    Write-Host ("Filled    {0}" -f $key)
  }

  # references: REF1, REF2, ... replace the placeholder paragraph
  $refs = @()
  for ($n = 1; $n -le 200; $n++) { $k = "REF$n"; if ($v.ContainsKey($k) -and $v[$k] -ne '') { $refs += $v[$k] } }
  if ($refs.Count -gt 0) {
    foreach ($p in $doc.Paragraphs) {
      if ($p.Range.Text.StartsWith('[TBD: add the references')) {
        $p.Range.Text = ($refs -join "`r") + "`r"
        Write-Host ("Filled    REFERENCES ({0} entries)" -f $refs.Count)
        break
      }
    }
  } else { Write-Host 'Skipped   REFERENCES (none given)' }

  $doc.Repaginate()
  $null = $doc.Fields.Update()
  foreach ($t in $doc.TablesOfContents) { $t.Update() }
  foreach ($t in $doc.TablesOfFigures)  { $t.Update() }
  $doc.Repaginate()

  $left = ([regex]::Matches($doc.Content.Text, '\[TBD')).Count
  $pages = $doc.ComputeStatistics(2)

  $docPath = [string]$OutDoc; $pdfPath = [string]$OutPdf
  $doc.SaveAs2([ref]$docPath, [ref]16)
  $doc.SaveAs2([ref]$pdfPath, [ref]17)
  Write-Host ''
  Write-Host "Pages: $pages"
  Write-Host "Placeholders still open: $left"
  Write-Host "Written: $OutDoc"
  Write-Host "Written: $OutPdf"
}
catch {
  Write-Host 'Could not build the report. Make sure Microsoft Word is installed and the files are not open.'
  exit 1
}
finally {
  if ($doc)  { try { $doc.Close(0) } catch {} }
  if ($word) { try { $word.Quit() } catch {} }
}
