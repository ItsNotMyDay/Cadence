from datetime import UTC, datetime

import pytest

import app.services.ai_job_queue as queue
from app.models.ai_job import AIJob
from app.models.project import Project
from app.models.user import User


@pytest.mark.asyncio
async def test_job_is_claimed_atomically_and_completed(test_session_factory, monkeypatch):
    monkeypatch.setattr(queue, "async_session_factory", test_session_factory)

    async with test_session_factory() as session:
        user = User(
            username="queue-owner",
            display_name="Queue Owner",
            password_hash="not-used-in-this-test",
        )
        session.add(user)
        await session.flush()

        project = Project(user_id=user.id, title="Queue test project")
        session.add(project)
        await session.flush()

        job = AIJob(
            user_id=user.id,
            project_id=project.id,
            job_type="decompose_project",
            status="queued",
            input_json={"project": {"title": project.title}},
            max_attempts=3,
        )
        session.add(job)
        await session.commit()
        job_id = job.id

    claimed_id = await queue.claim_next_job("worker-test")
    assert claimed_id == job_id

    # A second claim cannot acquire the row while the first worker holds it.
    assert await queue.claim_next_job("worker-test-2") is None

    claimed_job = await queue.load_claimed_job(job_id, "worker-test")
    assert claimed_job is not None
    assert claimed_job.status == "running"
    assert claimed_job.attempt_count == 1

    assert await queue.renew_lease(job_id, "worker-test") is True
    assert await queue.complete_job(
        job_id,
        "worker-test",
        {"summary": "A validated draft", "assumptions": [], "tasks": []},
    ) is True

    async with test_session_factory() as session:
        stored = await session.get(AIJob, job_id)
        assert stored is not None
        assert stored.status == "succeeded"
        assert stored.result_json["summary"] == "A validated draft"
        assert stored.locked_by is None
        assert stored.lease_expires_at is None


@pytest.mark.asyncio
async def test_failed_attempt_is_requeued_with_backoff(test_session_factory, monkeypatch):
    monkeypatch.setattr(queue, "async_session_factory", test_session_factory)

    async with test_session_factory() as session:
        user = User(
            username="retry-owner",
            display_name="Retry Owner",
            password_hash="not-used-in-this-test",
        )
        session.add(user)
        await session.flush()
        project = Project(user_id=user.id, title="Retry project")
        session.add(project)
        await session.flush()
        job = AIJob(
            user_id=user.id,
            project_id=project.id,
            job_type="decompose_project",
            status="queued",
            input_json={"project": {"title": project.title}},
            max_attempts=3,
        )
        session.add(job)
        await session.commit()
        job_id = job.id

    assert await queue.claim_next_job("worker-retry") == job_id
    await queue.fail_or_retry_job(
        job_id,
        "worker-retry",
        error_code="strata_timeout",
        error_message="Strata timed out",
    )

    async with test_session_factory() as session:
        stored = await session.get(AIJob, job_id)
        assert stored is not None
        assert stored.status == "queued"
        assert stored.attempt_count == 1
        assert stored.available_at.replace(tzinfo=UTC) > datetime.now(UTC)
        assert stored.error_code == "strata_timeout"

    # Backoff prevents a failed request from being picked immediately in a tight loop.
    assert await queue.claim_next_job("worker-retry-2") is None
