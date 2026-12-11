from collections import defaultdict
from datetime import UTC, date, datetime
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from fastapi import APIRouter, Depends, HTTPException, Query, Response, status
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.api.v1.dependencies import get_current_user, get_db_session
from app.models.calendar import CalendarTask
from app.models.planning import DailyPlan, DailyPlanItem
from app.models.project import Project
from app.models.task import Task
from app.models.user import User, UserPreference
from app.schemas.calendar import (
    CalendarDayRead,
    CalendarItemRead,
    CalendarPeriodRead,
    CalendarTaskCreate,
    CalendarTaskRead,
    CalendarTaskUpdate,
)

router = APIRouter(prefix="/calendar", tags=["calendar"])
WEEKDAY_CODES = ("mon", "tue", "wed", "thu", "fri", "sat", "sun")


def _today_for_user(user: User) -> date:
    try:
        timezone = ZoneInfo(user.timezone)
    except (ZoneInfoNotFoundError, ValueError):
        timezone = UTC
    return datetime.now(timezone).date()


def _date_range(start: date, days: int) -> list[date]:
    return [date.fromordinal(start.toordinal() + offset) for offset in range(days)]


@router.get("", response_model=CalendarPeriodRead)
async def read_calendar(
    start_date: date | None = None,
    days: int = Query(default=7, ge=1, le=60),
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db_session),
) -> CalendarPeriodRead:
    start = start_date or _today_for_user(current_user)
    period_dates = _date_range(start, days)
    end = period_dates[-1]

    preferences = await db.get(UserPreference, current_user.id)
    preference_capacity = preferences.daily_capacity_minutes if preferences else 90
    working_days = (
        {value.lower() for value in preferences.working_days if isinstance(value, str)}
        if preferences
        else {"mon", "tue", "wed", "thu", "fri"}
    )

    plans_result = await db.scalars(
        select(DailyPlan).where(
            DailyPlan.user_id == current_user.id,
            DailyPlan.plan_date >= start,
            DailyPlan.plan_date <= end,
        )
    )
    plans = {plan.plan_date: plan for plan in plans_result.all()}

    item_rows = await db.execute(
        select(DailyPlanItem, DailyPlan.plan_date, Task, Project)
        .join(DailyPlan, DailyPlan.id == DailyPlanItem.daily_plan_id)
        .join(Task, Task.id == DailyPlanItem.task_id)
        .join(Project, Project.id == Task.project_id)
        .where(
            DailyPlan.user_id == current_user.id,
            DailyPlan.plan_date >= start,
            DailyPlan.plan_date <= end,
        )
        .order_by(DailyPlan.plan_date, DailyPlanItem.position)
    )
    items_by_date: dict[date, list[CalendarItemRead]] = defaultdict(list)
    for item, plan_date, task, project in item_rows.all():
        task_status = task.status if task.status in ("done", "in_progress", "cancelled") else item.status
        items_by_date[plan_date].append(
            CalendarItemRead(
                id=f"planned-{item.id}",
                kind="project_task",
                task_id=task.id,
                title=task.title,
                subtitle=project.title,
                planned_minutes=item.planned_minutes,
                status=task_status,
                due_date=task.due_date or project.target_date,
                scheduled_time=task.scheduled_time,
            )
        )

    personal_result = await db.scalars(
        select(CalendarTask)
        .where(
            CalendarTask.user_id == current_user.id,
            CalendarTask.scheduled_date >= start,
            CalendarTask.scheduled_date <= end,
        )
        .order_by(CalendarTask.scheduled_date, CalendarTask.created_at)
    )
    for task in personal_result.all():
        items_by_date[task.scheduled_date].append(
            CalendarItemRead(
                id=task.id,
                kind="personal_task",
                task_id=None,
                title=task.title,
                subtitle="Личная задача",
                planned_minutes=task.estimate_minutes or 0,
                status=task.status,
                due_date=None,
                scheduled_time=task.scheduled_time,
            )
        )

    day_reads: list[CalendarDayRead] = []
    for plan_date in period_dates:
        plan = plans.get(plan_date)
        is_working_day = WEEKDAY_CODES[plan_date.weekday()] in working_days
        capacity = (
            (plan.capacity_minutes if plan is not None else preference_capacity)
            if is_working_day
            else 0
        )
        buffer = (
            plan.buffer_minutes
            if plan is not None and is_working_day
            else int(capacity * 0.20)
        )
        items = items_by_date.get(plan_date, [])
        planned = sum(
            item.planned_minutes
            for item in items
            if item.status not in ("skipped", "cancelled")
        )
        available = max(0, capacity - buffer)
        day_reads.append(
            CalendarDayRead(
                date=plan_date,
                capacity_minutes=capacity,
                buffer_minutes=buffer,
                planned_minutes=planned,
                free_minutes=max(0, available - planned),
                overload_minutes=max(0, planned - available),
                items=items,
            )
        )

    return CalendarPeriodRead(start_date=start, end_date=end, days=day_reads)


@router.post(
    "/tasks",
    response_model=CalendarTaskRead,
    status_code=status.HTTP_201_CREATED,
)
async def create_calendar_task(
    payload: CalendarTaskCreate,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db_session),
) -> CalendarTask:
    title = payload.title.strip()
    if not title:
        raise HTTPException(status_code=422, detail="Task title cannot be empty")

    task = CalendarTask(
        user_id=current_user.id,
        title=title,
        description=payload.description,
        scheduled_date=payload.scheduled_date,
        estimate_minutes=payload.estimate_minutes,
        scheduled_time=payload.scheduled_time,
    )
    db.add(task)
    await db.commit()
    await db.refresh(task)
    return task


@router.patch("/tasks/{task_id}", response_model=CalendarTaskRead)
async def update_calendar_task(
    task_id: str,
    payload: CalendarTaskUpdate,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db_session),
) -> CalendarTask:
    task = await db.scalar(
        select(CalendarTask).where(
            CalendarTask.id == task_id,
            CalendarTask.user_id == current_user.id,
        )
    )
    if task is None:
        raise HTTPException(status_code=404, detail="Calendar task not found")

    changes = payload.model_dump(exclude_unset=True)
    for field in ("title", "scheduled_date", "status"):
        if field in changes and changes[field] is None:
            raise HTTPException(status_code=422, detail=f"{field} cannot be null")

    for field, value in changes.items():
        if field == "title":
            value = value.strip()
            if not value:
                raise HTTPException(status_code=422, detail="Task title cannot be empty")
        setattr(task, field, value)

    await db.commit()
    await db.refresh(task)
    return task


@router.delete("/tasks/{task_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_calendar_task(
    task_id: str,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db_session),
) -> Response:
    task = await db.scalar(
        select(CalendarTask).where(
            CalendarTask.id == task_id,
            CalendarTask.user_id == current_user.id,
        )
    )
    if task is None:
        raise HTTPException(status_code=404, detail="Calendar task not found")

    await db.delete(task)
    await db.commit()
    return Response(status_code=status.HTTP_204_NO_CONTENT)
