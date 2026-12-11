from collections import defaultdict
from datetime import UTC, date, datetime
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from fastapi import APIRouter, Depends, Query
from sqlalchemy import delete, select
from sqlalchemy.ext.asyncio import AsyncSession

from app.api.v1.dependencies import get_current_user, get_db_session
from app.models.calendar import CalendarTask
from app.models.planning import DailyPlan, DailyPlanItem
from app.models.project import Project
from app.models.task import Task, TaskDependency
from app.models.user import User, UserPreference
from app.schemas.planning import (
    PlannedTaskRead,
    PlanningDayRead,
    PlanningGenerateRequest,
    PlanningGenerateResponse,
    PlanningPeriodRead,
    UnscheduledTaskRead,
)
from app.services.scheduler import (
    FixedScheduleItem,
    ScheduleTask,
    generate_schedule,
)

router = APIRouter(prefix="/planning", tags=["planning"])


def _today_for_user(user: User) -> date:
    try:
        timezone = ZoneInfo(user.timezone)
    except (ZoneInfoNotFoundError, ValueError):
        timezone = UTC
    return datetime.now(timezone).date()


def _date_range(start_date: date, days: int) -> list[date]:
    return [date.fromordinal(start_date.toordinal() + offset) for offset in range(days)]


def _period_from_schedule(
    start_date: date,
    result,
) -> PlanningGenerateResponse:
    days: list[PlanningDayRead] = []
    for day in result.days:
        items = [
            PlannedTaskRead(
                task_id=item.task_id,
                project_id=item.project_id,
                task_title=item.task_title,
                project_title=item.project_title,
                planned_minutes=item.planned_minutes,
                status=item.status,
                position=item.position,
                due_date=item.due_date,
                continuation=item.continuation,
            )
            for item in day.items
        ]
        days.append(
            PlanningDayRead(
                date=day.plan_date,
                capacity_minutes=day.capacity_minutes,
                buffer_minutes=day.buffer_minutes,
                reserved_minutes=day.reserved_minutes,
                planned_minutes=day.planned_minutes,
                free_minutes=day.free_minutes,
                items=items,
            )
        )

    end_date = result.days[-1].plan_date
    return PlanningGenerateResponse(
        start_date=start_date,
        end_date=end_date,
        scheduled_minutes=result.scheduled_minutes,
        days=days,
        unscheduled_tasks=[
            UnscheduledTaskRead(
                task_id=item.task_id,
                title=item.title,
                project_title=item.project_title,
                remaining_minutes=item.remaining_minutes,
                reason=item.reason,
                blocked_by=list(item.blocked_by),
                estimate_was_assumed=item.estimate_was_assumed,
            )
            for item in result.unscheduled_tasks
        ],
        buffer_percent=0,
    )


@router.post("/generate", response_model=PlanningGenerateResponse)
async def generate_user_plan(
    payload: PlanningGenerateRequest,
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db_session),
) -> PlanningGenerateResponse:
    start_date = payload.start_date or _today_for_user(current_user)
    period_dates = _date_range(start_date, payload.days)
    end_date = period_dates[-1]

    preferences = await db.get(UserPreference, current_user.id)
    preference_capacity = preferences.daily_capacity_minutes if preferences else 90
    working_days = (
        preferences.working_days
        if preferences
        else ["mon", "tue", "wed", "thu", "fri"]
    )
    working_days = [
        day.lower()
        for day in working_days
        if isinstance(day, str)
    ]
    buffer_percent = payload.buffer_percent

    projects_and_tasks = await db.execute(
        select(Task, Project)
        .join(Project, Project.id == Task.project_id)
        .where(
            Task.user_id == current_user.id,
            Project.user_id == current_user.id,
            Project.status == "active",
        )
    )
    task_rows = list(projects_and_tasks.all())
    task_map = {task.id: task for task, _project in task_rows}
    project_map = {project.id: project for _task, project in task_rows}

    children_by_parent: dict[str, list[str]] = defaultdict(list)
    for task, _project in task_rows:
        if task.parent_task_id:
            children_by_parent[task.parent_task_id].append(task.id)

    leaf_cache: dict[str, set[str]] = {}

    def leaf_descendants(task_id: str) -> set[str]:
        if task_id in leaf_cache:
            return leaf_cache[task_id]
        children = children_by_parent.get(task_id, [])
        if not children:
            leaves = {task_id}
        else:
            leaves = set()
            for child_id in children:
                leaves.update(leaf_descendants(child_id))
        leaf_cache[task_id] = leaves
        return leaves

    def inherited_status(task: Task) -> str:
        status_value = task.status
        parent_id = task.parent_task_id
        while parent_id:
            parent = task_map.get(parent_id)
            if parent is None:
                break
            if parent.status == "cancelled":
                return "cancelled"
            if parent.status == "done":
                return "done"
            parent_id = parent.parent_task_id
        return status_value

    def inherited_start_date(task: Task, project: Project) -> date | None:
        candidates = [value for value in (task.start_date, project.start_date) if value is not None]
        parent_id = task.parent_task_id
        while parent_id:
            parent = task_map.get(parent_id)
            if parent is None:
                break
            if parent.start_date is not None:
                candidates.append(parent.start_date)
            parent_id = parent.parent_task_id
        return max(candidates) if candidates else None

    def inherited_due_date(task: Task, project: Project) -> date | None:
        if task.due_date:
            return task.due_date
        parent_id = task.parent_task_id
        while parent_id:
            parent = task_map.get(parent_id)
            if parent is None:
                break
            if parent.due_date:
                return parent.due_date
            parent_id = parent.parent_task_id
        return project.target_date

    leaf_ids = {
        task_id
        for task_id in task_map
        if not children_by_parent.get(task_id)
    }
    schedule_tasks = [
        ScheduleTask(
            id=task_id,
            project_id=task_map[task_id].project_id,
            project_title=project_map[task_map[task_id].project_id].title,
            title=task_map[task_id].title,
            estimate_minutes=task_map[task_id].estimate_minutes,
            priority=task_map[task_id].priority,
            status=inherited_status(task_map[task_id]),
            due_date=inherited_due_date(
                task_map[task_id],
                project_map[task_map[task_id].project_id],
            ),
            project_target_date=project_map[task_map[task_id].project_id].target_date,
            position=task_map[task_id].position,
            start_date=inherited_start_date(
                task_map[task_id],
                project_map[task_map[task_id].project_id],
            ),
        )
        for task_id in sorted(leaf_ids)
    ]

    dependency_result = await db.scalars(
        select(TaskDependency).where(TaskDependency.user_id == current_user.id)
    )
    prerequisites: dict[str, set[str]] = defaultdict(set)
    for dependency in dependency_result.all():
        dependent_leaves = leaf_descendants(dependency.task_id)
        prerequisite_leaves = leaf_descendants(dependency.depends_on_task_id)
        for dependent_id in dependent_leaves:
            prerequisites[dependent_id].update(prerequisite_leaves - {dependent_id})

    existing_plans_result = await db.scalars(
        select(DailyPlan).where(
            DailyPlan.user_id == current_user.id,
            DailyPlan.plan_date >= start_date,
            DailyPlan.plan_date <= end_date,
        )
    )
    plan_by_date = {plan.plan_date: plan for plan in existing_plans_result.all()}

    item_rows_result = await db.execute(
        select(DailyPlanItem, DailyPlan.plan_date, Task, Project)
        .join(DailyPlan, DailyPlan.id == DailyPlanItem.daily_plan_id)
        .join(Task, Task.id == DailyPlanItem.task_id)
        .join(Project, Project.id == Task.project_id)
        .where(DailyPlan.user_id == current_user.id)
    )
    item_rows = list(item_rows_result.all())

    completed_minutes: dict[str, int] = defaultdict(int)
    in_progress_minutes: dict[str, int] = defaultdict(int)
    future_planned_minutes: dict[str, int] = defaultdict(int)
    future_planned_ids: set[str] = set()
    fixed_by_date: dict[date, list[FixedScheduleItem]] = defaultdict(list)

    for item, plan_date, task, project in item_rows:
        if item.status == "done":
            completed_minutes[task.id] += item.planned_minutes
        elif item.status == "in_progress":
            in_progress_minutes[task.id] += item.planned_minutes
        elif item.status == "planned" and plan_date > end_date:
            future_planned_minutes[task.id] += item.planned_minutes
            future_planned_ids.add(task.id)

        if start_date <= plan_date <= end_date and item.status in ("done", "in_progress"):
            fixed_by_date[plan_date].append(
                FixedScheduleItem(
                    task_id=task.id,
                    project_id=project.id,
                    project_title=project.title,
                    task_title=task.title,
                    planned_minutes=item.planned_minutes,
                    status=item.status,
                    position=item.position,
                    due_date=task.due_date or project.target_date,
                )
            )

    reserved_result = await db.scalars(
        select(CalendarTask).where(
            CalendarTask.user_id == current_user.id,
            CalendarTask.scheduled_date >= start_date,
            CalendarTask.scheduled_date <= end_date,
            CalendarTask.status == "todo",
        )
    )
    reserved_minutes_by_date: dict[date, int] = defaultdict(int)
    for personal_task in reserved_result.all():
        reserved_minutes_by_date[personal_task.scheduled_date] += personal_task.estimate_minutes or 0

    # Only replace unfinished generated items in the requested period. Completed and
    # currently active items remain fixed commitments.
    replaceable_items = (
        select(DailyPlanItem.id)
        .join(DailyPlan, DailyPlan.id == DailyPlanItem.daily_plan_id)
        .where(
            DailyPlan.user_id == current_user.id,
            DailyPlan.plan_date >= start_date,
            DailyPlan.plan_date <= end_date,
            DailyPlanItem.status.in_(("planned", "skipped")),
        )
    )
    await db.execute(
        delete(DailyPlanItem)
        .where(DailyPlanItem.id.in_(replaceable_items))
        .execution_options(synchronize_session=False)
    )

    capacities: dict[date, int] = {}
    for plan_date in period_dates:
        plan = plan_by_date.get(plan_date)
        if plan is None:
            plan = DailyPlan(
                user_id=current_user.id,
                plan_date=plan_date,
                capacity_minutes=preference_capacity,
                buffer_minutes=0,
            )
            db.add(plan)
            plan_by_date[plan_date] = plan

        capacity = (
            payload.daily_capacity_minutes
            if payload.daily_capacity_minutes is not None
            else plan.capacity_minutes
            if plan.created_at is not None
            else preference_capacity
        )
        plan.capacity_minutes = capacity
        plan.buffer_minutes = min(capacity, int(capacity * buffer_percent / 100))
        capacities[plan_date] = capacity

    await db.flush()

    result = generate_schedule(
        tasks=schedule_tasks,
        prerequisites=dict(prerequisites),
        start_date=start_date,
        days=payload.days,
        working_days=working_days,
        capacities_by_date=capacities,
        buffer_percent=buffer_percent,
        completed_minutes_by_task=dict(completed_minutes),
        in_progress_minutes_by_task=dict(in_progress_minutes),
        future_planned_minutes_by_task=dict(future_planned_minutes),
        future_planned_task_ids=future_planned_ids,
        fixed_items_by_date=dict(fixed_by_date),
        reserved_minutes_by_date=dict(reserved_minutes_by_date),
    )

    for day in result.days:
        plan = plan_by_date[day.plan_date]
        new_items = [
            DailyPlanItem(
                user_id=current_user.id,
                daily_plan_id=plan.id,
                task_id=item.task_id,
                planned_minutes=item.planned_minutes,
                position=item.position,
                status="planned",
            )
            for item in day.items
            if item.status == "planned"
        ]
        db.add_all(new_items)

    await db.commit()
    response = _period_from_schedule(start_date, result)
    response.buffer_percent = buffer_percent
    return response


@router.get("", response_model=PlanningPeriodRead)
async def get_user_plan(
    start_date: date | None = None,
    days: int = Query(default=14, ge=1, le=60),
    current_user: User = Depends(get_current_user),
    db: AsyncSession = Depends(get_db_session),
) -> PlanningPeriodRead:
    start = start_date or _today_for_user(current_user)
    dates = _date_range(start, days)
    end = dates[-1]

    plans_result = await db.scalars(
        select(DailyPlan)
        .where(
            DailyPlan.user_id == current_user.id,
            DailyPlan.plan_date >= start,
            DailyPlan.plan_date <= end,
        )
        .order_by(DailyPlan.plan_date)
    )
    plans = {plan.plan_date: plan for plan in plans_result.all()}

    item_result = await db.execute(
        select(DailyPlanItem, Task, Project)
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
    items_by_date: dict[date, list[PlannedTaskRead]] = defaultdict(list)
    for item, task, project in item_result.all():
        items_by_date[item.daily_plan_id].append(
            PlannedTaskRead(
                task_id=task.id,
                project_id=project.id,
                task_title=task.title,
                project_title=project.title,
                planned_minutes=item.planned_minutes,
                status=item.status,
                position=item.position,
                due_date=task.due_date or project.target_date,
                continuation=False,
            )
        )

    reserved_result = await db.scalars(
        select(CalendarTask).where(
            CalendarTask.user_id == current_user.id,
            CalendarTask.scheduled_date >= start,
            CalendarTask.scheduled_date <= end,
            CalendarTask.status != "skipped",
        )
    )
    reserved_by_date: dict[date, int] = defaultdict(int)
    for personal_task in reserved_result.all():
        reserved_by_date[personal_task.scheduled_date] += personal_task.estimate_minutes or 0

    day_reads: list[PlanningDayRead] = []
    for plan_date in dates:
        plan = plans.get(plan_date)
        capacity = plan.capacity_minutes if plan else 0
        buffer = plan.buffer_minutes if plan else 0
        items = items_by_date.get(plan.id, []) if plan else []
        planned = sum(item.planned_minutes for item in items)
        reserved = reserved_by_date.get(plan_date, 0)
        day_reads.append(
            PlanningDayRead(
                date=plan_date,
                capacity_minutes=capacity,
                buffer_minutes=buffer,
                reserved_minutes=reserved,
                planned_minutes=planned,
                free_minutes=max(0, capacity - buffer - planned - reserved),
                items=items,
            )
        )

    return PlanningPeriodRead(
        start_date=start,
        end_date=end,
        scheduled_minutes=sum(day.planned_minutes for day in day_reads),
        days=day_reads,
        unscheduled_tasks=[],
    )
