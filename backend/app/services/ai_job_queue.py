import uuid
from datetime import UTC, datetime, timedelta

from sqlalchemy import select, text, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import settings
from app.db.session import async_session_factory
from app.models.ai_job import AIJob


def utc_now() -> datetime:
    return datetime.now(UTC)


def retry_delay_seconds(attempt_count: int) -> int:
    exponent = max(0, attempt_count - 1)
    delay = settings.ai_worker_retry_base_seconds * (2**exponent)
    return min(delay, settings.ai_worker_retry_max_seconds)


async def claim_next_job(worker_id: str) -> str | None:
    now = utc_now()
    lease_expires_at = now + timedelta(seconds=settings.ai_worker_lease_seconds)

    # A single conditional UPDATE with RETURNING is the atomic claim operation.
    # SQLite serializes writers; two workers cannot successfully claim the same row.
    statement = text(
        """
        UPDATE ai_jobs
        SET status = 'running',
            locked_by = :worker_id,
            lease_expires_at = :lease_expires_at,
            started_at = COALESCE(started_at, :now),
            attempt_count = attempt_count + 1
        WHERE id = (
            SELECT id
            FROM ai_jobs
            WHERE status = 'queued' AND available_at <= :now
            ORDER BY created_at, id
            LIMIT 1
        )
        AND status = 'queued'
        RETURNING id
        """
    )

    async with async_session_factory() as session:
        result = await session.execute(
            statement,
            {
                "worker_id": worker_id,
                # Text SQL bypasses SQLAlchemy's DateTime bind processor. Pass the
                # same timezone-normalized SQLite representation used by the dialect.
                "lease_expires_at": lease_expires_at.replace(tzinfo=None).isoformat(sep=" "),
                "now": now.replace(tzinfo=None).isoformat(sep=" "),
            },
        )
        job_id = result.scalar_one_or_none()
        await session.commit()
        return job_id


async def load_claimed_job(job_id: str, worker_id: str) -> AIJob | None:
    async with async_session_factory() as session:
        return await session.scalar(
            select(AIJob).where(
                AIJob.id == job_id,
                AIJob.status == "running",
                AIJob.locked_by == worker_id,
            )
        )


async def renew_lease(job_id: str, worker_id: str) -> bool:
    now = utc_now()
    async with async_session_factory() as session:
        result = await session.execute(
            update(AIJob)
            .where(
                AIJob.id == job_id,
                AIJob.status == "running",
                AIJob.locked_by == worker_id,
            )
            .values(
                lease_expires_at=now + timedelta(seconds=settings.ai_worker_lease_seconds)
            )
            .execution_options(synchronize_session=False)
        )
        await session.commit()
        return result.rowcount == 1


async def complete_job(job_id: str, worker_id: str, result_json: dict) -> bool:
    now = utc_now()
    async with async_session_factory() as session:
        result = await session.execute(
            update(AIJob)
            .where(
                AIJob.id == job_id,
                AIJob.status == "running",
                AIJob.locked_by == worker_id,
            )
            .values(
                status="succeeded",
                result_json=result_json,
                error_code=None,
                error_message=None,
                locked_by=None,
                lease_expires_at=None,
                finished_at=now,
            )
            .execution_options(synchronize_session=False)
        )
        await session.commit()
        return result.rowcount == 1


async def fail_or_retry_job(
    job_id: str,
    worker_id: str,
    *,
    error_code: str,
    error_message: str,
    permanent: bool = False,
) -> None:
    now = utc_now()
    async with async_session_factory() as session:
        job = await session.scalar(
            select(AIJob).where(
                AIJob.id == job_id,
                AIJob.status == "running",
                AIJob.locked_by == worker_id,
            )
        )
        if job is None:
            return

        should_retry = not permanent and job.attempt_count < job.max_attempts
        job.status = "queued" if should_retry else "failed"
        job.available_at = now + timedelta(seconds=retry_delay_seconds(job.attempt_count))
        job.error_code = error_code[:60]
        job.error_message = error_message[:1000]
        job.locked_by = None
        job.lease_expires_at = None
        job.finished_at = None if should_retry else now
        await session.commit()


async def release_job_for_shutdown(job_id: str, worker_id: str) -> None:
    now = utc_now()
    async with async_session_factory() as session:
        await session.execute(
            update(AIJob)
            .where(
                AIJob.id == job_id,
                AIJob.status == "running",
                AIJob.locked_by == worker_id,
            )
            .values(
                status="queued",
                available_at=now,
                locked_by=None,
                lease_expires_at=None,
            )
            .execution_options(synchronize_session=False)
        )
        await session.commit()


async def recover_expired_jobs() -> int:
    now = utc_now()
    async with async_session_factory() as session:
        expired = await session.scalars(
            select(AIJob).where(
                AIJob.status == "running",
                AIJob.lease_expires_at.is_not(None),
                AIJob.lease_expires_at < now,
            )
        )
        recovered = 0
        for job in expired:
            recovered += 1
            should_retry = job.attempt_count < job.max_attempts
            job.status = "queued" if should_retry else "failed"
            job.available_at = now + timedelta(seconds=retry_delay_seconds(job.attempt_count))
            job.error_code = "worker_lease_expired"
            job.error_message = "The worker stopped before completing this job."
            job.locked_by = None
            job.lease_expires_at = None
            job.finished_at = None if should_retry else now
        await session.commit()
        return recovered


async def enqueue_job(
    session: AsyncSession,
    *,
    user_id: str,
    project_id: str,
    job_type: str,
    input_json: dict,
) -> AIJob:
    job = AIJob(
        id=str(uuid.uuid4()),
        user_id=user_id,
        project_id=project_id,
        job_type=job_type,
        status="queued",
        input_json=input_json,
        max_attempts=3,
    )
    session.add(job)
    await session.commit()
    await session.refresh(job)
    return job
