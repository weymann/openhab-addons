<#
.SYNOPSIS
  Gets the SingleKey ID authorization code for the openHAB "Bosch Thermotechnology" binding.
.DESCRIPTION
  Asks for the authUrl of the account bridge, opens it in the browser, and catches the redirect
  with a temporary handler for the com.buderus.tt.dashtt:// scheme (current user only, removed
  afterward). The printed code, which is also copied to the clipboard, goes into the bridge
  field "pasteAuthorizationRedirectUrl".
#>
$AuthUrl = Read-Host 'Paste the authUrl from the openHAB bridge'
if (-not $AuthUrl) { Write-Host 'No URL given.'; exit 1 }

$key = 'HKCU:\Software\Classes\com.buderus.tt.dashtt'
$tmp = Join-Path $env:TEMP 'buderus-redirect.txt'
Remove-Item $tmp -ErrorAction SilentlyContinue

try {
    # Register a handler for the scheme (current user only)
    New-Item "$key\shell\open\command" -Force | Out-Null
    Set-ItemProperty $key -Name '(Default)' -Value 'URL:Buderus Login'
    Set-ItemProperty $key -Name 'URL Protocol' -Value ''
    $cmd = 'powershell.exe -NoProfile -WindowStyle Hidden -Command "Set-Content -LiteralPath ''{0}'' -Value ''%1''"' -f $tmp
    Set-ItemProperty "$key\shell\open\command" -Name '(Default)' -Value $cmd

    Start-Process $AuthUrl
    Write-Host 'Log in in the browser. If it asks whether to open an application, confirm.'
    Write-Host 'Waiting for the redirect (5 minutes max) ...'

    $deadline = (Get-Date).AddMinutes(5)
    while (-not (Test-Path $tmp) -and (Get-Date) -lt $deadline) { Start-Sleep -Seconds 1 }

    if (Test-Path $tmp) {
        Start-Sleep -Milliseconds 300
        $url = (Get-Content -LiteralPath $tmp -Raw).Trim()
        if ($url -match '[?&]code=([^&]+)') {
            $code = [uri]::UnescapeDataString($Matches[1])
            Set-Clipboard -Value $code
            Write-Host "`nCode (also copied to the clipboard):`n$code"
        } elseif ($url -match '[?&]error=([^&]+)') {
            Write-Host "`nLogin failed: $([uri]::UnescapeDataString($Matches[1]))"
        } else {
            Write-Host "`nNo code found in the redirect:`n$url"
        }
    } else {
        Write-Host 'Timed out: no redirect received.'
    }
}
finally {
    # Always remove the handler again
    Remove-Item -Recurse -Force $key -ErrorAction SilentlyContinue
    Remove-Item $tmp -ErrorAction SilentlyContinue
}
