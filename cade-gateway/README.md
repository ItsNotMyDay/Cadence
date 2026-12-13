# Cade Gateway

Small Windows-friendly Python bridge from Cade Android to Strata on the same PC.

## Network layout

```text
Cade Android -- HTTPS + Bearer token (private Tailscale tailnet) --> Tailscale Serve
  --> http://127.0.0.1:8765 --> Cade Gateway (FastAPI) --> http://127.0.0.1:8080/v1 --> Strata
```

Gateway binds only to loopback. Strata stays on `http://127.0.0.1:8080/v1`. Do not expose Strata directly, do not use Tailscale Funnel, and never commit `.env`.

## Install on Windows

Requirements: Windows 10/11, Python 3.11+ with the `py` launcher, Strata running locally, and Tailscale installed and signed in.

```powershell
cd path\to\Cadence\cade-gateway
.\setup.ps1
```

Setup creates a venv, installs packages and creates `.env` with a cryptographically random Gateway token. Keep it private. Default Strata URL is `http://127.0.0.1:8080/v1`. Edit `.env` only if Strata uses another local port or requires its own API key.

## Run and test

PowerShell window 1:

```powershell
.\run.ps1
```

PowerShell window 2:

```powershell
.\smoke.ps1
```

Smoke test checks health, rejects requests without a token, lists models and makes a real non-streaming completion. It requires Strata to be running.

Endpoints: `GET /health` (health only), authenticated `GET /v1/models`, authenticated `POST /v1/chat/completions`. SSE chunks are passed through as they arrive.\n\nAuthenticated memory endpoints: `GET /v1/memory` downloads the stored snapshot, `PUT /v1/memory` merges up to 60 text-only conversations by ID and timestamp, and `DELETE /v1/memory` clears the Gateway copy. The SQLite database is stored at `data/cade-memory.sqlite3` by default (override with `CADE_MEMORY_DB`). Requests are capped at 2 MB; each chat stores at most 80 messages. The database is local to the PC and is not sent to Strata. Back it up only to a private location.

## Publish privately through Tailscale Serve

Make sure PC and phone are connected to the same tailnet and HTTPS certificates are enabled. With Gateway running:

```powershell
tailscale serve --bg 8765
tailscale serve status
```

Tailscale prints a private HTTPS address such as `https://<pc-name>.<tailnet-name>.ts.net`. Do not enable Funnel. Serve terminates TLS and forwards to loopback.

## Configure Cade Android

In Cade → Settings:
- API URL: `https://<pc-name>.<tailnet-name>.ts.net/v1`
- API key: the value of `CADE_API_TOKEN` from the PC's `.env`.

For emulator-only development on the same PC, you can instead use `http://10.0.2.2:8765/v1`. This is a local, unencrypted test route; do not use it over a LAN. The production phone route should use the Tailscale HTTPS URL.

## Security

- Gateway token is independent of Strata's optional API key. Strata's key remains server-side.
- Constant-time token comparison; credentials are not logged.
- Gateway binds to `127.0.0.1`; Tailscale Serve is the only remote entry point.
- Restrict access to the PC using tailnet ACLs. Never enable Funnel.
- Rotate the token by editing `CADE_API_TOKEN` in `.env`, restarting Gateway and updating Cade's API key setting.
