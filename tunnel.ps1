# LiveFleet - zestawia tunel HTTPS, wylapuje adres, pokazuje go duzym
# tekstem i kopiuje do schowka. Uruchamiane przez start.bat.

$ErrorActionPreference = 'SilentlyContinue'
Set-Location $PSScriptRoot

$cf     = Join-Path $PSScriptRoot 'cloudflared.exe'
$outLog = Join-Path $env:TEMP 'livefleet-cf-out.log'
$errLog = Join-Path $env:TEMP 'livefleet-cf-err.log'
Remove-Item $outLog, $errLog -ErrorAction SilentlyContinue

Write-Host ''
Write-Host '  Zestawiam tunel HTTPS (chwila cierpliwosci)...' -ForegroundColor Yellow

$proc = Start-Process -FilePath $cf `
    -ArgumentList 'tunnel', '--url', 'http://localhost:5173' `
    -NoNewWindow -PassThru -RedirectStandardOutput $outLog -RedirectStandardError $errLog

# Czekamy az w logach pojawi sie adres trycloudflare.com (max ~60 s)
$url = $null
for ($i = 0; $i -lt 60 -and -not $url; $i++) {
    Start-Sleep -Milliseconds 1000
    $text = (Get-Content $errLog, $outLog -ErrorAction SilentlyContinue) -join "`n"
    $m = [regex]::Match($text, 'https://[a-z0-9-]+\.trycloudflare\.com')
    if ($m.Success) { $url = $m.Value }
    if ($proc.HasExited) { break }
}

Clear-Host
$line = '=' * 64
if ($url) {
    try { Set-Clipboard -Value $url } catch {}
    Write-Host ''
    Write-Host "  $line" -ForegroundColor Green
    Write-Host '     ADRES DLA KOLEGI  (otworz na telefonie)' -ForegroundColor Green
    Write-Host "  $line" -ForegroundColor Green
    Write-Host ''
    Write-Host "      $url  " -ForegroundColor Black -BackgroundColor Green
    Write-Host ''
    Write-Host '  ^ adres jest juz w SCHOWKU - wystarczy wkleic i wyslac.' -ForegroundColor Gray
    Write-Host "  $line" -ForegroundColor Green
    Write-Host ''
    Write-Host '  Kolega loguje sie kontem KIEROWCY i zezwala na GPS.' -ForegroundColor DarkGray
    Write-Host '  NIE ZAMYKAJ tego okna - trzyma tunel przy zyciu.' -ForegroundColor Yellow
} else {
    Write-Host ''
    Write-Host '  Nie udalo sie uzyskac adresu tunelu.' -ForegroundColor Red
    Write-Host '  Sprawdz internet oraz czy frontend dziala na http://localhost:5173' -ForegroundColor Red
}

# Trzymamy okno i tunel przy zyciu; sprzatamy przy zamknieciu okna.
try {
    Wait-Process -Id $proc.Id
} finally {
    if (-not $proc.HasExited) { Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue }
}
