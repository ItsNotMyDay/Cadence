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

Start the API in the first PowerShell window:

    uv run uvicorn app.main:app --reload --host 127.0.0.1 --port 8000

Start the AI Worker in a second PowerShell window:

    uv run python -m app.workers.ai_worker

The Worker is a separate process, not a separate microservice. It uses the same SQLite file and configuration as the API.

Useful URLs:

- API health: http://127.0.0.1:8000/api/v1/health
- OpenAPI docs: http://127.0.0.1:8000/docs

## Strata integration

Cadence expects the Strata server to run on the same PC as the backend.

Default OpenAI-compatible base URL:

    http://127.0.0.1:8080/v1

Set STRATA_BASE_URL if Strata uses another host or port. If Strata has an API key configured, set STRATA_API_KEY in .env. Do not expose the Strata port to the mobile application: the mobile client communicates with Cadence only.

The adapter sends chat completion requests to /v1/chat/completions with a JSON Schema response format. Cadence validates the decoded response again with Pydantic before the result becomes available to the user.

The endpoint GET /api/v1/system/llm reports whether Strata is reachable and which model IDs it exposes. A stopped Strata server is not a startup failure; projects, tasks and the API remain usable.

## AI decomposition workflow

1. The authenticated client requests POST /api/v1/projects/{project_id}/ai/decomposition-jobs.
2. The API stores an immutable project/preferences snapshot and returns HTTP 202 with a job ID.
3. The separate Worker atomically claims the job from SQLite and calls Strata.
4. The Worker validates the structured result, then stores it as a draft. It does not create tasks automatically.
5. The client polls GET /api/v1/ai/jobs/{job_id}. The user can cancel an active job with POST /api/v1/ai/jobs/{job_id}/cancel.
6. Only after user confirmation does POST /api/v1/ai/jobs/{job_id}/apply add the proposed task tree and its dependencies to the project.

The task tree is applied in one database transaction and the same draft cannot be applied twice.

## Daily planning

- POST /api/v1/planning/generate creates or regenerates a calendar period for the authenticated user. Request fields: start_date (defaults to the user's local date), days (1-60, default 14), optional daily_capacity_minutes, and buffer_percent (0-50, default 20).
- GET /api/v1/planning reads a previously generated period. It accepts start_date and days.
- The planner considers tasks from active projects, leaf tasks in a task hierarchy, task dependencies, task and project deadlines, priority, estimates, completed work, active plan items, the user's working days and daily capacity.
- A task without an estimate is treated as a 30-minute task for this planning run and marked with estimate_was_assumed when it remains unscheduled. This does not write an estimate back to the task.
- Long tasks can be split across days. A dependent task becomes available only after its prerequisites are completed in the generated schedule.
- The configured buffer is reserved first. With 90 available minutes and a 20% buffer, the planner schedules at most 72 minutes.
- Regeneration replaces only planned and skipped items inside the requested date range. Completed and in-progress items are kept as fixed commitments. Plans outside the requested period are not deleted.
- Work already scheduled after the requested period is not duplicated inside the new period. Tasks blocked by a dependency or left beyond the available capacity are listed in the response.

The scheduler is deterministic and does not call the LLM. AI is used to break down a project; calendar placement is handled by explicit rules so the same inputs produce the same plan.

## Worker reliability

- SQLite WAL mode, foreign keys and busy timeout are enabled on database connections.
- A job is claimed with one conditional UPDATE ... RETURNING statement.
- Worker leases are renewed while Strata is generating.
- Expired leases are recovered after an unclean Worker exit.
- Transient failures are retried with bounded exponential backoff; permanent request errors are marked failed.
- Run one Worker process for the local Strata instance initially.

## Development commands

    uv run ruff check .
    uv run alembic upgrade head
    uv run pytest

## Current implementation scope

The backend now includes:

- SQLite connection setup with foreign keys, WAL mode and a busy timeout.
- Alembic migrations.
- Users, projects, hierarchical tasks, task dependencies, daily plans and refresh sessions.
- Login, refresh-token rotation, logout and current-user endpoints.
- User-scoped project and task endpoints.
- A SQLite-backed queue and separate AI Worker.
- OpenAI-compatible Strata integration with JSON Schema output and Pydantic validation.
- User-confirmed task-tree application.
- Deterministic daily planning with dependency and capacity constraints.
