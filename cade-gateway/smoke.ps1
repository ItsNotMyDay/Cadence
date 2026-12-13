param([string]$BaseUrl = "http://127.0.0.1:8765", [string]$Token = "")
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot
if (-not $Token) {
  if (-not (Test-Path ".env")) { throw "Нет .env. Сначала запусти setup.ps1" }
  $line = Get-Content ".env" | Where-Object { $_ -match "^CADE_API_TOKEN=" } | Select-Object -First 1
  $Token = ($line -replace "^CADE_API_TOKEN=", "").Trim()
}
if (-not $Token) { throw "CADE_API_TOKEN не найден" }
$health = Invoke-RestMethod "$BaseUrl/health"
if ($health.status -ne "ok") { throw "Health check failed" }
Write-Host "[OK] Gateway health"
try {
  Invoke-RestMethod "$BaseUrl/v1/models" -ErrorAction Stop | Out-Null
  throw "Unauthorized request unexpectedly succeeded"
} catch {
  if ($_.Exception.Response.StatusCode.value__ -ne 401) { throw }
}
Write-Host "[OK] Missing token rejected"
$headers = @{ Authorization = "Bearer $Token" }
$models = Invoke-RestMethod "$BaseUrl/v1/models" -Headers $headers
if (-not $models.data) { throw "Strata returned no models. Check Strata and STRATA_BASE_URL." }
Write-Host "[OK] Models: $($models.data.Count)"
$payload = @{ model = $models.data[0].id; messages = @(@{ role = "user"; content = "Ответь одним словом: готово" }); stream = $false } | ConvertTo-Json -Depth 10
$answer = Invoke-RestMethod "$BaseUrl/v1/chat/completions" -Method Post -Headers $headers -ContentType "application/json" -Body $payload
if (-not $answer.choices) { throw "Strata chat completion returned no choices" }
Write-Host "[OK] Non-streaming completion"
Write-Host "Все локальные проверки пройдены."
