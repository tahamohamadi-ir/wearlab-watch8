# One command: build Bronze/Silver/Gold from a folder of sessions and open the dashboard.
#   .\viewer.ps1 D:\Project\received_s9 [-Out data] [-Tz 3.5] [-Port 8765]
param([Parameter(Mandatory)][string]$Sessions, [string]$Out = "data", [double]$Tz = 0, [int]$Port = 8765)
Set-Location $PSScriptRoot
python -m wearlab.pipeline $Sessions --out $Out --tz $Tz
if ($LASTEXITCODE -eq 0) { python -m wearlab.dashboard $Out --port $Port --open }
