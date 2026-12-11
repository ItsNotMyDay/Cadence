from datetime import date
from typing import Literal

from pydantic import BaseModel, Field


class PlanningGenerateRequest(BaseModel):
    start_date: date | None = None
    days: int = Field(default=14, ge=1, le=60)
    daily_capacity_minutes: int | None = Field(default=None, ge=0, le=1440)
    buffer_percent: int = Field(default=20, ge=0, le=50)


class PlannedTaskRead(BaseModel):
    task_id: str
    project_id: str
    task_title: str
    project_title: str
    planned_minutes: int
    status: Literal["planned", "in_progress", "done", "skipped"]
    position: int
    due_date: date | None
    continuation: bool = False


class PlanningDayRead(BaseModel):
    date: date
    capacity_minutes: int
    buffer_minutes: int
    reserved_minutes: int = 0
    planned_minutes: int
    free_minutes: int
    items: list[PlannedTaskRead]


class UnscheduledTaskRead(BaseModel):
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
    blocked_by: list[str] = Field(default_factory=list)
    estimate_was_assumed: bool = False


class PlanningPeriodRead(BaseModel):
    start_date: date
    end_date: date
    scheduled_minutes: int
    days: list[PlanningDayRead]
    unscheduled_tasks: list[UnscheduledTaskRead] = Field(default_factory=list)


class PlanningGenerateResponse(PlanningPeriodRead):
    buffer_percent: int
