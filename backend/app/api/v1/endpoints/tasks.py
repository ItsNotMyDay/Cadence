import uuid

from fastapi import APIRouter, Depends, HTTPException, Response, status
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.api.v1.dependencies import get_current_user, get_db_session
from app.models.base import utc_now
from app.models.project import Project
from app.models.task import Task
from app.models.user import User
from app.schemas.task import TaskCreate, TaskRead, TaskUpdate

router = APIRouter(tags=["tasks"])


@router.get("/projects/{project_id}/tasks", response_model=list[TaskRead])
async def list_project_tasks(
    project_id: str,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db_session),
) -> list[Task]:
    project = await db.scalar(
        select(Project).where(Project.id == project_id, Project.user_id == current_user.id)
    )
    if project is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Project not found")

    result = await db.scalars(
        select(Task)
        .where(Task.user_id == current_user.id, Task.project_id == project_id)
        .order_by(Task.position, Task.created_at)
    )
    return list(result.all())


@router.post(
    "/projects/{project_id}/tasks",
    response_model=TaskRead,
    status_code=status.HTTP_201_CREATED,
)
async def create_task(
    project_id: str,
    payload: TaskCreate,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db_session),
) -> Task:
    project = await db.scalar(
        select(Project).where(Project.id == project_id, Project.user_id == current_user.id)
    )
    if project is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Project not found")

    if payload.parent_task_id is not None:
        parent = await db.scalar(
            select(Task).where(
                Task.id == payload.parent_task_id,
                Task.user_id == current_user.id,
                Task.project_id == project_id,
            )
        )
        if parent is None:
            raise HTTPException(
                status_code=status.HTTP_422_UNPROCESSABLE_ENTITY,
                detail="Parent task must belong to the same project",
            )

    title = payload.title.strip()
    if not title:
        raise HTTPException(status_code=422, detail="Task title cannot be empty")

    task = Task(
        id=str(uuid.uuid4()),
        user_id=current_user.id,
        project_id=project_id,
        parent_task_id=payload.parent_task_id,
        title=title,
        description=payload.description,
        estimate_minutes=payload.estimate_minutes,
        start_date=payload.start_date,
        due_date=payload.due_date,
        scheduled_time=payload.scheduled_time,
        priority=payload.priority,
        position=payload.position,
    )
    db.add(task)
    await db.commit()
    await db.refresh(task)
    return task


@router.patch("/tasks/{task_id}", response_model=TaskRead)
async def update_task(
    task_id: str,
    payload: TaskUpdate,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db_session),
) -> Task:
    task = await db.scalar(
        select(Task).where(Task.id == task_id, Task.user_id == current_user.id)
    )
    if task is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Task not found")

    changes = payload.model_dump(exclude_unset=True)
    for field in ("title", "priority", "position", "status"):
        if field in changes and changes[field] is None:
            raise HTTPException(status_code=422, detail=f"{field} cannot be null")

    next_start = changes.get("start_date", task.start_date)
    next_end = changes.get("due_date", task.due_date)
    if next_start and next_end and next_end < next_start:
        raise HTTPException(
            status_code=422,
            detail="Task end date cannot be earlier than start date",
        )

    for field, value in changes.items():
        if field == "title":
            value = value.strip()
            if not value:
                raise HTTPException(status_code=422, detail="Task title cannot be empty")
        setattr(task, field, value)

    if "status" in changes:
        task.completed_at = utc_now() if task.status == "done" else None

    await db.commit()
    await db.refresh(task)
    return task


@router.delete("/tasks/{task_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_task(
    task_id: str,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db_session),
) -> Response:
    task = await db.scalar(
        select(Task).where(Task.id == task_id, Task.user_id == current_user.id)
    )
    if task is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Task not found")

    await db.delete(task)
    await db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)
