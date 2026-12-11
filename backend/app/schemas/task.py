from datetime import date, datetime
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field

TaskStatus = Literal["todo", "in_progress", "done", "cancelled"]


class TaskCreate(BaseModel):
    title: str = Field(min_length=1, max_length=200)
    description: str | None = Field(default=None, max_length=10_000)
    parent_task_id: str | None = None
    estimate_minutes: int | None = Field(default=None, gt=0, le=100_000)
    due_date: date | None = None
    priority: int = Field(default=3, ge=1, le=5)
    position: int = Field(default=0, ge=0)


class TaskUpdate(BaseModel):
    title: str | None = Field(default=None, min_length=1, max_length=200)
    description: str | None = Field(default=None, max_length=10_000)
    estimate_minutes: int | None = Field(default=None, gt=0, le=100_000)
    due_date: date | None = None
    priority: int | None = Field(default=None, ge=1, le=5)
    position: int | None = Field(default=None, ge=0)
    status: TaskStatus | None = None


class TaskRead(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: str
    project_id: str
    parent_task_id: str | None
    title: str
    description: str | None
    estimate_minutes: int | None
    due_date: date | None
    priority: int
    position: int
    status: TaskStatus
    completed_at: datetime | None
    created_at: datetime
    updated_at: datetime
