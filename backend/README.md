# Cadence Backend

FastAPI backend for Cadence. The backend owns authentication, user data, planning rules and all communication with the local LLM runtime.

## Requirements

- Python 3.12
- uv
- Git

The mobile toolchain and Android Studio are not required to run the backend.

## Windows setup (PowerShell)

Run these commands from the repository root:

    cd backend
    uv sync
    Copy-Item .env.example .env

Open .env and replace JWT_SECRET_KEY with a unique random value. A value can be generated with:

    python -c "import secrets; print(secrets.token_urlsafe(48))"

Create the database schema:

    uv run alembic upgrade head

Create the first user (the command securely prompts for a password):

    uv run python -m scripts.create_user

Start the API:

    uv run uvicorn app.main:app --reload --host 127.0.0.1 --port 8000

Useful URLs:

- API health: http://127.0.0.1:8000/api/v1/health
- OpenAPI docs: http://127.0.0.1:8000/docs

## Strata integration

Cadence expects the Strata server to run on the same PC as the backend.

Default OpenAI-compatible base URL:

    http://127.0.0.1:8080/v1

Set STRATA_BASE_URL if Strata uses another host or port. If Strata has an API key configured, set STRATA_API_KEY in .env. Do not expose the Strata port to the mobile application: the mobile client communicates with Cadence only.

The API endpoint GET /api/v1/system/llm reports whether Strata is reachable and which model IDs it exposes. A stopped Strata server is not a startup failure; ordinary Cadence features remain available.

## Development commands

    uv run ruff check .
    uv run ruff format --check .
    uv run pytest

## Current implementation scope

The initial backend foundation includes:

- SQLite connection setup with foreign keys, WAL mode and a busy timeout.
- Alembic migrations.
- Users, projects, hierarchical tasks, task dependencies, daily plans, AI jobs and refresh sessions as database entities.
- Login, refresh-token rotation, logout and current-user endpoints.
- User-scoped project and task endpoints.
- Strata connectivity and model discovery.

Daily-plan APIs, AI job processing, task scheduling and LLM decomposition are subsequent implementation stages.
