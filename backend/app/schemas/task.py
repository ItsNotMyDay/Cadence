from datetime import date, datetime, time
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator

TaskStatus = Literal["todo", "in_progress", "done", "cancelled"]


class TaskCreate(BaseModel):
    title: str = Field(min_length=1, max_length=200)
    description: str | None = Field(default=None, max_length=10_000)
    parent_task_id: str | None = None
    estimate_minutes: int | None = Field(default=None, gt=0, le=100_000)
    start_date: date | None = None
    due_date: date | None = None
    scheduled_time: time | None = None
    priority: int = Field(default=3, ge=1, le=5)
    position: int = Field(default=0, ge=0)

    @model_validator(mode="after")
    def validate_date_range(self):
        if self.start_date and self.due_date and self.due_date < self.start_date:
            raise ValueError("Task end date cannot be earlier than start date")
        return self


class TaskUpdate(BaseModel):
    title: str | None = Field(default=None, min_length=1, max_length=200)
    description: str | None = Field(default=None, max_length=10_000)
    estimate_minutes: int | None = Field(default=None, gt=0, le=100_000)
    start_date: date | None = None
    due_date: date | None = None
    scheduled_time: time | None = None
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
    start_date: date | None
    due_date: date | None
    scheduled_time: time | None
    priority: int
    position: int
    status: TaskStatus
    completed_at: datetime | None
    created_at: datetime
    updated_at: datetime
