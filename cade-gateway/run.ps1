$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot
if (-not (Test-Path ".venv")) { throw "Сначала запусти .\setup.ps1" }
if (-not (Test-Path ".env")) { throw "Не найден .env. Сначала запусти .\setup.ps1" }
& ".\.venv\Scripts\python.exe" -m uvicorn app:app --host 127.0.0.1 --port 8765
