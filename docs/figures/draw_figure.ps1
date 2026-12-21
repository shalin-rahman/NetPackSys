param([string]$spec,[string]$out)
Add-Type -AssemblyName System.Drawing
$s = Get-Content $spec -Raw | ConvertFrom-Json
$bmp = New-Object System.Drawing.Bitmap([int]$s.w,[int]$s.h)
$g = [System.Drawing.Graphics]::FromImage($bmp)
$g.SmoothingMode='AntiAlias'; $g.TextRenderingHint='AntiAliasGridFit'
$g.Clear([System.Drawing.Color]::White)
$fs=[single]$s.font
$font = New-Object System.Drawing.Font('Arial',$fs,[System.Drawing.FontStyle]::Regular,[System.Drawing.GraphicsUnit]::Pixel)
$bold = New-Object System.Drawing.Font('Arial',$fs,[System.Drawing.FontStyle]::Bold,[System.Drawing.GraphicsUnit]::Pixel)
$ital = New-Object System.Drawing.Font('Arial',$fs,[System.Drawing.FontStyle]::Italic,[System.Drawing.GraphicsUnit]::Pixel)
$black=[System.Drawing.Brushes]::Black
$cap = New-Object System.Drawing.Drawing2D.AdjustableArrowCap(5,5)
$pen = New-Object System.Drawing.Pen([System.Drawing.Color]::FromArgb(40,40,40),4); $pen.CustomEndCap=$cap
$dpen = New-Object System.Drawing.Pen([System.Drawing.Color]::FromArgb(40,40,40),4); $dpen.DashStyle='Dash'; $dpen.CustomEndCap=(New-Object System.Drawing.Drawing2D.AdjustableArrowCap(7,7,$false))
$sf = New-Object System.Drawing.StringFormat; $sf.Alignment='Center'; $sf.LineAlignment='Center'
$sl = New-Object System.Drawing.StringFormat; $sl.Alignment='Near'; $sl.LineAlignment='Center'
$lh=$fs*1.22
foreach($b in $s.boxes){
  $fill = switch($b.k){ 'a'{'#DCE6F2'} 'b'{'#E2EFDA'} 'c'{'#FFF2CC'} 'd'{'#F2DCDB'} 'g'{'#EDEDED'} default{'#FFFFFF'} }
  $br = New-Object System.Drawing.SolidBrush([System.Drawing.ColorTranslator]::FromHtml($fill))
  $r = New-Object System.Drawing.Rectangle([int]$b.x,[int]$b.y,[int]$b.w,[int]$b.h)
  $g.FillRectangle($br,$r); $g.DrawRectangle((New-Object System.Drawing.Pen([System.Drawing.Color]::Black,3)),$r)
  $lines=($b.t -replace "#","") -split "\n"
  $tot=0; foreach($l in $lines){ if($l -eq '---'){$tot+=16}else{$tot+=$lh} }
  $y=[single]$b.y+([single]$b.h-$tot)/2
  $left = ($b.al -eq 'l')
  for($i=0;$i -lt $lines.Count;$i++){
    $l=$lines[$i]
    if($l -eq '---'){ $g.DrawLine((New-Object System.Drawing.Pen([System.Drawing.Color]::Black,2)),[single]$b.x,($y+8),[single]($b.x+$b.w),($y+8)); $y+=16; continue }
    $f=$font; if($i -eq 0 -and $b.t.StartsWith("#")){$f=$bold}
    if($l.StartsWith('<<')){$f=$ital}
    if($left -and $i -gt 0 -and -not $l.StartsWith('<<')){ $rl=New-Object System.Drawing.RectangleF(([single]$b.x+14),$y,([single]$b.w-20),($lh+2)); $g.DrawString($l,$f,$black,$rl,$sl) }
    else { $rl=New-Object System.Drawing.RectangleF([single]$b.x,$y,[single]$b.w,($lh+2)); $g.DrawString($l,$f,$black,$rl,$sf) }
    $y+=$lh
  }
}
$plain = New-Object System.Drawing.Pen([System.Drawing.Color]::FromArgb(40,40,40),4); $dplain = New-Object System.Drawing.Pen([System.Drawing.Color]::FromArgb(110,110,110),3); $dplain.DashStyle='Dash'
foreach($a in $s.arrows){ $p=$pen; if($a.Count -gt 4){ if($a[4] -eq 'd'){$p=$dpen} elseif($a[4] -eq 'n'){$p=$plain} elseif($a[4] -eq 'dn'){$p=$dplain} }; $g.DrawLine($p,[single]$a[0],[single]$a[1],[single]$a[2],[single]$a[3]) }
foreach($l in $s.labels){ $g.DrawString($l.t,$font,$black,[single]$l.x,[single]$l.y) }
$bmp.Save($out,[System.Drawing.Imaging.ImageFormat]::Png)
