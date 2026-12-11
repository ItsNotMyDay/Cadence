from datetime import date, datetime
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator

ProjectStatus = Literal["active", "paused", "completed", "archived"]


class ProjectCreate(BaseModel):
    title: str = Field(min_length=1, max_length=160)
    description: str | None = Field(default=None, max_length=10_000)
    start_date: date | None = None
    target_date: date | None = None

    @model_validator(mode="after")
    def validate_date_range(self):
        if self.start_date and self.target_date and self.target_date < self.start_date:
            raise ValueError("Project end date cannot be earlier than start date")
        return self


class ProjectUpdate(BaseModel):
    title: str | None = Field(default=None, min_length=1, max_length=160)
    description: str | None = Field(default=None, max_length=10_000)
    start_date: date | None = None
    target_date: date | None = None
    status: ProjectStatus | None = None


class ProjectRead(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: str
    title: str
    description: str | None
    start_date: date | None
    target_date: date | None
    status: ProjectStatus
    created_at: datetime
    updated_at: datetime
