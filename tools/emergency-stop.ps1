# Emergency stop helper (issue #14). ASCII only on purpose: Windows PowerShell 5.1 misreads UTF-8 files without a BOM.
#
#   .\tools\emergency-stop.ps1 status
#   .\tools\emergency-stop.ps1 stop   -Reason "why you stop"
#   .\tools\emergency-stop.ps1 resume -Reason "why you resume"
#
# stop   : the app stops sending NEW orders to the broker (plans, alerts, price collection and fill reconciliation keep running).
# resume : lifts the stop. Plans created before the stop that were never sent are expired and recalculated.
# The reason is required and is sent as UTF-8, so Korean text works. Resuming is never automatic.

param(
    [Parameter(Mandatory = $true, Position = 0)]
    [ValidateSet('status', 'stop', 'resume')]
    [string]$Action,

    [string]$Reason,

    [string]$BaseUrl = 'http://localhost:8080'
)

$ErrorActionPreference = 'Stop'

if ($Action -eq 'status') {
    Invoke-RestMethod -Uri "$BaseUrl/api/emergency-stop" | ConvertTo-Json -Depth 5
    return
}

if ([string]::IsNullOrWhiteSpace($Reason)) {
    throw 'A reason is required: -Reason "..."'
}

$path = if ($Action -eq 'stop') { '/internal/emergency-stop' } else { '/internal/emergency-stop/resume' }
$json = @{ reason = $Reason } | ConvertTo-Json -Compress
$body = [System.Text.Encoding]::UTF8.GetBytes($json)

try {
    Invoke-RestMethod -Method Post -Uri "$BaseUrl$path" -Headers @{ 'X-Robo-Request' = '1' } `
        -ContentType 'application/json; charset=utf-8' -Body $body | ConvertTo-Json
}
catch {
    # Show the server's error message (400 = bad reason, 409 = not in a state that allows it)
    $response = $_.Exception.Response
    if ($response) {
        $reader = New-Object System.IO.StreamReader($response.GetResponseStream(), [System.Text.Encoding]::UTF8)
        Write-Host ("HTTP {0}: {1}" -f [int]$response.StatusCode, $reader.ReadToEnd())
    }
    throw
}
