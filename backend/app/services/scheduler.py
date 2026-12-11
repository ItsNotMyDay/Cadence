from __future__ import annotations

from collections.abc import Sequence
from dataclasses import dataclass, field
from datetime import date
from typing import Literal

WEEKDAY_CODES = ("mon", "tue", "wed", "thu", "fri", "sat", "sun")


@dataclass(frozen=True)
class ScheduleTask:
    id: str
    project_id: str
    project_title: str
    title: str
    estimate_minutes: int | None
    priority: int
    status: str
    due_date: date | None
    project_target_date: date | None
    position: int = 0
    start_date: date | None = None


@dataclass(frozen=True)
class FixedScheduleItem:
    task_id: str
    project_id: str
    project_title: str
    task_title: str
    planned_minutes: int
    status: str
    position: int
    due_date: date | None = None
    continuation: bool = False


@dataclass(frozen=True)
class PlannedItem:
    task_id: str
    project_id: str
    project_title: str
    task_title: str
    planned_minutes: int
    status: str
    position: int
    due_date: date | None
    continuation: bool = False


@dataclass
class ScheduleDay:
    plan_date: date
    capacity_minutes: int
    buffer_minutes: int
    reserved_minutes: int = 0
    items: list[PlannedItem] = field(default_factory=list)

    @property
    def planned_minutes(self) -> int:
        return sum(item.planned_minutes for item in self.items)

    @property
    def free_minutes(self) -> int:
        return max(0, self.capacity_minutes - self.buffer_minutes - self.planned_minutes - self.reserved_minutes)


@dataclass(frozen=True)
class UnscheduledTask:
    task_id: str
    title: str
    project_title: str
    remaining_minutes: int
    reason: Literal[
        "dependency_blocked",
        "capacity",
        "no_working_days",
        "already_scheduled",
        "not_started",
    ]
    blocked_by: tuple[str, ...] = ()
    estimate_was_assumed: bool = False


@dataclass
class ScheduleResult:
    days: list[ScheduleDay]
    unscheduled_tasks: list[UnscheduledTask]

    @property
    def scheduled_minutes(self) -> int:
        return sum(day.planned_minutes for day in self.days)


def generate_schedule(
    *,
    tasks: Sequence[ScheduleTask],
    prerequisites: dict[str, set[str]],
    start_date: date,
    days: int,
    working_days: Sequence[str],
    capacities_by_date: dict[date, int],
    buffer_percent: int,
    completed_minutes_by_task: dict[str, int] | None = None,
    in_progress_minutes_by_task: dict[str, int] | None = None,
    future_planned_minutes_by_task: dict[str, int] | None = None,
    future_planned_task_ids: set[str] | None = None,
    fixed_items_by_date: dict[date, list[FixedScheduleItem]] | None = None,
    reserved_minutes_by_date: dict[date, int] | None = None,
    assumed_estimate_minutes: int = 30,
) -> ScheduleResult:
    """Build a stable, dependency-aware schedule without making any database calls."""
    completed_minutes_by_task = completed_minutes_by_task or {}
    in_progress_minutes_by_task = in_progress_minutes_by_task or {}
    future_planned_minutes_by_task = future_planned_minutes_by_task or {}
    future_planned_task_ids = future_planned_task_ids or set()
    fixed_items_by_date = fixed_items_by_date or {}
    reserved_minutes_by_date = reserved_minutes_by_date or {}

    working = {day.lower() for day in working_days if day.lower() in WEEKDAY_CODES}
    task_by_id = {task.id: task for task in tasks}
    remaining: dict[str, int] = {}
    assumed: dict[str, bool] = {}
    completed_ids: set[str] = set()

    for task in tasks:
        if task.status == "done":
            completed_ids.add(task.id)
            continue
        if task.status == "cancelled":
            continue

        was_assumed = task.estimate_minutes is None
        estimate = task.estimate_minutes or assumed_estimate_minutes
        completed_minutes = completed_minutes_by_task.get(task.id, 0)
        used = completed_minutes
        used += in_progress_minutes_by_task.get(task.id, 0)
        used += future_planned_minutes_by_task.get(task.id, 0)
        remaining[task.id] = max(0, estimate - used)
        assumed[task.id] = was_assumed

        # In-progress or future planned minutes consume capacity, but do not complete
        # a prerequisite. Only completed work (or the explicit task status) unlocks it.
        if completed_minutes >= estimate and task.id not in future_planned_task_ids:
            completed_ids.add(task.id)

    schedule_days: list[ScheduleDay] = []
    assigned_anywhere: set[str] = set()

    for offset in range(days):
        plan_date = date.fromordinal(start_date.toordinal() + offset)
        capacity = max(0, capacities_by_date.get(plan_date, 0))
        buffer = min(capacity, int(capacity * buffer_percent / 100))
        fixed = sorted(
            fixed_items_by_date.get(plan_date, []),
            key=lambda item: item.position,
        )
        day = ScheduleDay(
            plan_date=plan_date,
            capacity_minutes=capacity,
            buffer_minutes=buffer,
            reserved_minutes=max(0, reserved_minutes_by_date.get(plan_date, 0)),
            items=[
                PlannedItem(
                    task_id=item.task_id,
                    project_id=item.project_id,
                    project_title=item.project_title,
                    task_title=item.task_title,
                    planned_minutes=item.planned_minutes,
                    status=item.status,
                    position=item.position,
                    due_date=item.due_date,
                    continuation=item.continuation,
                )
                for item in fixed
            ],
        )
        schedule_days.append(day)

        if WEEKDAY_CODES[plan_date.weekday()] not in working:
            continue

        available = max(0, capacity - buffer - day.planned_minutes - day.reserved_minutes)
        worked_today = {item.task_id for item in fixed}

        while available > 0:
            ready = [
                task
                for task in tasks
                if task.status in ("todo", "in_progress")
                and remaining.get(task.id, 0) > 0
                and task.id not in future_planned_task_ids
                and task.id not in worked_today
                and (task.start_date is None or plan_date >= task.start_date)
                and prerequisites.get(task.id, set()).issubset(completed_ids)
            ]
            if not ready:
                break

            ready.sort(
                key=lambda task: (
                    -task.priority,
                    task.due_date or task.project_target_date or date.max,
                    0 if task.status == "in_progress" else 1,
                    task.position,
                    task.id,
                )
            )
            task = ready[0]
            allocated = min(remaining[task.id], available)
            day.items.append(
                PlannedItem(
                    task_id=task.id,
                    project_id=task.project_id,
                    project_title=task.project_title,
                    task_title=task.title,
                    planned_minutes=allocated,
                    status="planned",
                    position=len(day.items),
                    due_date=task.due_date or task.project_target_date,
                    continuation=task.id in assigned_anywhere,
                )
            )
            available -= allocated
            remaining[task.id] -= allocated
            worked_today.add(task.id)
            assigned_anywhere.add(task.id)

            if remaining[task.id] == 0:
                completed_ids.add(task.id)

    unscheduled: list[UnscheduledTask] = []
    for task in tasks:
        minutes_left = remaining.get(task.id, 0)
        if minutes_left <= 0 or task.status in ("done", "cancelled"):
            continue

        if task.id in future_planned_task_ids:
            reason = "already_scheduled"
            blocked_by: tuple[str, ...] = ()
        else:
            blockers = tuple(
                sorted(
                    prerequisite_id
                    for prerequisite_id in prerequisites.get(task.id, set())
                    if prerequisite_id not in completed_ids
                )
            )
            if task_by_id[task.id].start_date is not None and task_by_id[task.id].start_date > schedule_days[-1].plan_date:
                reason = "not_started"
                blocked_by = ()
            elif blockers:
                reason = "dependency_blocked"
                blocked_by = blockers
            elif not working:
                reason = "no_working_days"
                blocked_by = ()
            else:
                reason = "capacity"
                blocked_by = ()

        unscheduled.append(
            UnscheduledTask(
                task_id=task.id,
                title=task.title,
                project_title=task.project_title,
                remaining_minutes=minutes_left,
                reason=reason,
                blocked_by=blocked_by,
                estimate_was_assumed=assumed.get(task.id, False),
            )
        )

    unscheduled.sort(
        key=lambda item: (
            -task_by_id[item.task_id].priority,
            task_by_id[item.task_id].due_date
            or task_by_id[item.task_id].project_target_date
            or date.max,
            item.task_id,
        )
    )
    return ScheduleResult(days=schedule_days, unscheduled_tasks=unscheduled)
