import uuid
from datetime import UTC, datetime

from fastapi import APIRouter, Depends, HTTPException, status
from sqlalchemy import select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.api.v1.dependencies import get_current_user, get_db_session
from app.models.ai_job import AIJob
from app.models.project import Project
from app.models.task import Task, TaskDependency
from app.models.user import User, UserPreference
from app.schemas.ai_job import (
    AIJobRead,
    ApplyDecompositionResponse,
    DecompositionRequest,
)
from app.schemas.decomposition import DecompositionDraft, DecompositionTask
from app.services.ai_job_queue import enqueue_job

router = APIRouter(tags=["ai-jobs"])


def _utc_now() -> datetime:
    return datetime.now(UTC)


@router.post(
    "/projects/{project_id}/ai/decomposition-jobs",
    response_model=AIJobRead,
    status_code=status.HTTP_202_ACCEPTED,
)
async def create_decomposition_job(
    project_id: str,
    payload: DecompositionRequest,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db_session),
) -> AIJob:
    project = await db.scalar(
        select(Project).where(
            Project.id == project_id,
            Project.user_id == current_user.id,
        )
    )
    if project is None:
        raise HTTPException(status_code=404, detail="Project not found")

    preferences = await db.get(UserPreference, current_user.id)
    preference_snapshot = {
        "timezone": current_user.timezone,
        "daily_capacity_minutes": preferences.daily_capacity_minutes if preferences else 90,
        "working_days": preferences.working_days if preferences else ["mon", "tue", "wed", "thu", "fri"],
        "preferred_break_minutes": preferences.preferred_break_minutes if preferences else 10,
    }
    input_snapshot = {
        "project": {
            "id": project.id,
            "title": project.title,
            "description": project.description or "",
            "target_date": project.target_date.isoformat() if project.target_date else None,
        },
        "preferences": preference_snapshot,
        "additional_context": (
            payload.additional_context.strip()
            if payload.additional_context and payload.additional_context.strip()
            else None
        ),
    }
    return await enqueue_job(
        db,
        user_id=current_user.id,
        project_id=project.id,
        job_type="decompose_project",
        input_json=input_snapshot,
    )


@router.get("/ai/jobs/{job_id}", response_model=AIJobRead)
async def get_ai_job(
    job_id: str,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db_session),
) -> AIJob:
    job = await db.scalar(
        select(AIJob).where(
            AIJob.id == job_id,
            AIJob.user_id == current_user.id,
        )
    )
    if job is None:
        raise HTTPException(status_code=404, detail="AI job not found")
    return job


@router.post("/ai/jobs/{job_id}/cancel", response_model=AIJobRead)
async def cancel_ai_job(
    job_id: str,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db_session),
) -> AIJob:
    job = await db.scalar(
        select(AIJob).where(
            AIJob.id == job_id,
            AIJob.user_id == current_user.id,
        )
    )
    if job is None:
        raise HTTPException(status_code=404, detail="AI job not found")
    if job.status not in ("queued", "running"):
        raise HTTPException(
            status_code=409,
            detail=f"Job cannot be cancelled from state '{job.status}'",
        )

    # Clearing the lease makes the Worker stop publishing the result on its next heartbeat.
    job.status = "cancelled"
    job.locked_by = None
    job.lease_expires_at = None
    job.finished_at = _utc_now()
    await db.commit()
    await db.refresh(job)
    return job


def _flatten_tasks(
    nodes: list[DecompositionTask],
    *,
    user_id: str,
    project_id: str,
    parent_task_id: str | None,
    task_ids: dict[str, str],
    dependencies: list[tuple[str, str]],
) -> list[Task]:
    rows: list[Task] = []
    for position, node in enumerate(nodes):
        task_id = str(uuid.uuid4())
        task_ids[node.task_key] = task_id
        rows.append(
            Task(
                id=task_id,
                user_id=user_id,
                project_id=project_id,
                parent_task_id=parent_task_id,
                title=node.title.strip(),
                description=node.description.strip(),
                estimate_minutes=node.estimate_minutes,
                priority=node.priority,
                position=position,
            )
        )
        dependencies.extend((node.task_key, dependency) for dependency in node.depends_on)
        rows.extend(
            _flatten_tasks(
                node.children,
                user_id=user_id,
                project_id=project_id,
                parent_task_id=task_id,
                task_ids=task_ids,
                dependencies=dependencies,
            )
        )
    return rows


@router.post(
    "/ai/jobs/{job_id}/apply",
    response_model=ApplyDecompositionResponse,
)
async def apply_decomposition(
    job_id: str,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db_session),
) -> ApplyDecompositionResponse:
    job = await db.scalar(
        select(AIJob).where(
            AIJob.id == job_id,
            AIJob.user_id == current_user.id,
        )
    )
    if job is None:
        raise HTTPException(status_code=404, detail="AI job not found")
    if job.status != "succeeded" or not isinstance(job.result_json, dict):
        raise HTTPException(status_code=409, detail="Only successfully completed jobs can be applied")
    if job.applied_at is not None:
        raise HTTPException(status_code=409, detail="This decomposition has already been applied")

    project = await db.scalar(
        select(Project).where(
            Project.id == job.project_id,
            Project.user_id == current_user.id,
        )
    )
    if project is None:
        raise HTTPException(status_code=404, detail="Project not found")

    try:
        draft = DecompositionDraft.model_validate(job.result_json)
    except Exception as exc:
        raise HTTPException(status_code=409, detail="Stored AI result failed validation") from exc

    # Claim the one-time apply operation in the same transaction as task creation.
    claimed = await db.execute(
        update(AIJob)
        .where(
            AIJob.id == job_id,
            AIJob.user_id == current_user.id,
            AIJob.status == "succeeded",
            AIJob.applied_at.is_(None),
        )
        .values(applied_at=_utc_now())
        .returning(AIJob.id)
        .execution_options(synchronize_session=False)
    )
    if claimed.scalar_one_or_none() is None:
        await db.rollback()
        raise HTTPException(status_code=409, detail="This decomposition was already applied")

    task_ids: dict[str, str] = {}
    dependency_keys: list[tuple[str, str]] = []
    task_rows = _flatten_tasks(
        draft.tasks,
        user_id=current_user.id,
        project_id=project.id,
        parent_task_id=None,
        task_ids=task_ids,
        dependencies=dependency_keys,
    )
    db.add_all(task_rows)
    db.add_all(
        [
            TaskDependency(
                id=str(uuid.uuid4()),
                user_id=current_user.id,
                project_id=project.id,
                task_id=task_ids[task_key],
                depends_on_task_id=task_ids[dependency_key],
            )
            for task_key, dependency_key in dependency_keys
        ]
    )
    await db.commit()

    root_task_ids = [task_ids[node.task_key] for node in draft.tasks]
    return ApplyDecompositionResponse(
        job_id=job_id,
        project_id=project.id,
        created_tasks=len(task_rows),
        root_task_ids=root_task_ids,
        message="The decomposition has been added to the project.",
    )
