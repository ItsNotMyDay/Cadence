from datetime import date, datetime, time
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field


class CalendarTaskCreate(BaseModel):
    title: str = Field(min_length=1, max_length=200)
    description: str | None = Field(default=None, max_length=10_000)
    scheduled_date: date
    estimate_minutes: int | None = Field(default=None, gt=0, le=1440)
    scheduled_time: time | None = None


class CalendarTaskUpdate(BaseModel):
    title: str | None = Field(default=None, min_length=1, max_length=200)
    description: str | None = Field(default=None, max_length=10_000)
    scheduled_date: date | None = None
    estimate_minutes: int | None = Field(default=None, gt=0, le=1440)
    scheduled_time: time | None = None
    status: Literal["todo", "done", "skipped"] | None = None


class CalendarTaskRead(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: str
    title: str
    description: str | None
    scheduled_date: date
    estimate_minutes: int | None
    scheduled_time: time | None
    status: Literal["todo", "done", "skipped"]
    created_at: datetime
    updated_at: datetime


class CalendarItemRead(BaseModel):
    id: str
    kind: Literal["project_task", "personal_task"]
    task_id: str | None
    title: str
    subtitle: str
    planned_minutes: int
    status: str
    due_date: date | None = None
    scheduled_time: time | None = None


class CalendarDayRead(BaseModel):
    date: date
    capacity_minutes: int
    buffer_minutes: int
    planned_minutes: int
    free_minutes: int
    overload_minutes: int
    items: list[CalendarItemRead]


class CalendarPeriodRead(BaseModel):
    start_date: date
    end_date: date
    days: list[CalendarDayRead]
