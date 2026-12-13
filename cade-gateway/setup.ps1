$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

if (-not (Get-Command py -ErrorAction SilentlyContinue)) {
    throw "Python Launcher (py) not found. Install Python 3.11 or newer."
}

if (-not (Test-Path ".venv")) {
    py -3 -m venv .venv
}

& ".\.venv\Scripts\python.exe" -m pip install --upgrade pip
& ".\.venv\Scripts\python.exe" -m pip install -r requirements.txt

if (-not (Test-Path ".env")) {
    $token = & ".\.venv\Scripts\python.exe" -c "import secrets; print(secrets.token_urlsafe(48))"
@"
STRATA_BASE_URL=http://127.0.0.1:8080/v1
STRATA_API_KEY=
CADE_API_TOKEN=$token
GATEWAY_HOST=127.0.0.1
GATEWAY_PORT=8765
UPSTREAM_CONNECT_TIMEOUT=10
UPSTREAM_READ_TIMEOUT=300
"@ | Set-Content -Encoding ascii ".env"
    Write-Host "Created .env with a unique token. Keep it secret; do not commit it."
}
else {
    Write-Host ".env already exists. Existing secrets were left unchanged."
}

Write-Host "Setup completed."
