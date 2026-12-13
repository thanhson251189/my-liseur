# Throwaway helper (manual use, not a Gradle test): turn a Chinese web-novel
# TXT into a minimal EPUB so Liseur can open it. Keeps the junk exactly as the
# source has it — repeated ad lines and duplicated chapter names included —
# which is what the mytextfix fork feature needs to clean.
#
# Usage: powershell -File hack/reproducer/txt2epub.ps1 <in.txt> <out.epub> [title]

param(
    [Parameter(Mandatory = $true)][string]$In,
    [Parameter(Mandatory = $true)][string]$Out,
    [string]$Title = "Test sach"
)

$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

$bytes = [System.IO.File]::ReadAllBytes($In)
$utf8Strict = New-Object System.Text.UTF8Encoding($false, $true)
try {
    $text = $utf8Strict.GetString($bytes)
    Write-Host "encoding: utf-8"
} catch {
    $text = [System.Text.Encoding]::GetEncoding(936).GetString($bytes)
    Write-Host "encoding: gb18030/gbk fallback"
}
$text = $text.TrimStart([char]0xFEFF).Replace("`r`n", "`n").Replace("`r", "`n")

function Esc([string]$s) {
    $s.Replace("&", "&amp;").Replace("<", "&lt;").Replace(">", "&gt;").Replace('"', "&quot;")
}

# Chapters start on a line like 第12章 标题 / 第一百零三章.
$chapterLine = '^\s*(第\s*[0-9零〇一二三四五六七八九十百千万两]{1,14}\s*[章节](\s|$|[:：、.])|序章|楔子|尾声|番外)'
$lines = $text -split "`n"
$chapters = New-Object System.Collections.Generic.List[object]
$current = $null
foreach ($line in $lines) {
    if ($line -match $chapterLine) {
        $current = [pscustomobject]@{ title = $line.Trim(); body = New-Object System.Collections.Generic.List[string] }
        $chapters.Add($current)
    } elseif ($current -ne $null) {
        if ($line.Trim() -ne '') { $current.body.Add($line.Trim()) }
    }
}
if ($chapters.Count -eq 0) {
    $current = [pscustomobject]@{ title = $Title; body = New-Object System.Collections.Generic.List[string] }
    $chapters.Add($current)
    foreach ($line in $lines) { if ($line.Trim() -ne '') { $current.body.Add($line.Trim()) } }
}
Write-Host ("chapters: {0}" -f $chapters.Count)
$dup = $chapters.title | Group-Object | Where-Object { $_.Count -gt 1 } | Sort-Object Count -Descending | Select-Object -First 5
foreach ($d in $dup) { Write-Host ("  trung ten x{0}: {1}" -f $d.Count, $d.Name) }

$style = @"
body { margin: 1em; }
h1 { font-size: 1.2em; }
p { text-indent: 2em; margin: 0.5em 0; }
"@

$opfItems = ($chapters | ForEach-Object -Begin { $i = 0 } -Process { $i++; '<item id="c{0}" href="c{1}.xhtml" media-type="application/xhtml+xml"/>' -f $i, ($i - 1) }) -join "`n      "
$opfSpine = ($chapters | ForEach-Object -Begin { $i = 0 } -Process { $i++; '<itemref idref="c{0}"/>' -f $i }) -join "`n      "
$ncxPoints = ($chapters | ForEach-Object -Begin { $i = 0 } -Process { $i++; '<navPoint id="n{0}" playOrder="{0}"><navLabel><text>{1}</text></navLabel><content src="c{2}.xhtml"/></navPoint>' -f $i, (Esc $_.title), ($i - 1) }) -join "`n      "

$container = '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>'
$opf = @"
<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="bookid">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:identifier id="bookid">urn:uuid:$([guid]::NewGuid())</dc:identifier>
    <dc:title>$(Esc $Title)</dc:title>
    <dc:language>zh</dc:language>
  </metadata>
  <manifest>
    <item id="nav" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
    <item id="css" href="style.css" media-type="text/css"/>
      $opfItems
  </manifest>
  <spine toc="nav">
      $opfSpine
  </spine>
</package>
"@
$ncx = @"
<?xml version="1.0" encoding="utf-8"?>
<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
  <head><meta name="dtb:uid" content="urn:uuid:test"/></head>
  <docTitle><text>$(Esc $Title)</text></docTitle>
  <navMap>
      $ncxPoints
  </navMap>
</ncx>
"@

if (Test-Path $Out) { Remove-Item $Out }
$zip = [System.IO.Compression.ZipFile]::Open($Out, [System.IO.Compression.ZipArchiveMode]::Create)
function Add-Entry($zip, $name, $content, $store) {
    $mode = if ($store) { [System.IO.Compression.CompressionLevel]::NoCompression } else { [System.IO.Compression.CompressionLevel]::Optimal }
    $entry = $zip.CreateEntry($name, $mode)
    $writer = New-Object System.IO.StreamWriter($entry.Open(), (New-Object System.Text.UTF8Encoding($false)))
    $writer.Write($content)
    $writer.Close()
}
Add-Entry $zip "mimetype" "application/epub+zip" $true
Add-Entry $zip "META-INF/container.xml" $container $false
Add-Entry $zip "OEBPS/content.opf" $opf $false
Add-Entry $zip "OEBPS/toc.ncx" $ncx $false
Add-Entry $zip "OEBPS/style.css" $style $false
for ($i = 0; $i -lt $chapters.Count; $i++) {
    $c = $chapters[$i]
    $paras = ($c.body | ForEach-Object { "<p>$(Esc $_)</p>" }) -join "`n"
    $xhtml = "<?xml version=""1.0"" encoding=""utf-8""?><html xmlns=""http://www.w3.org/1999/xhtml"" lang=""zh""><head><title>$(Esc $c.title)</title><link rel=""stylesheet"" type=""text/css"" href=""style.css""/></head><body><h1>$(Esc $c.title)</h1>`n$paras`n</body></html>"
    Add-Entry $zip ("OEBPS/c{0}.xhtml" -f $i) $xhtml $false
}
$zip.Dispose()
Write-Host ("wrote {0} ({1:N1} MB)" -f $Out, ((Get-Item $Out).Length / 1MB))
