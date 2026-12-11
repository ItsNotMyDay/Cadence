from datetime import datetime
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field

from app.schemas.decomposition import DecompositionDraft


AIJobStatus = Literal["queued", "running", "succeeded", "failed", "cancelled"]


class DecompositionRequest(BaseModel):
    additional_context: str | None = Field(default=None, max_length=4000)


class AIJobRead(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: str
    project_id: str | None
    job_type: str
    status: AIJobStatus
    result_json: dict | None
    error_code: str | None
    error_message: str | None
    attempt_count: int
    max_attempts: int
    created_at: datetime
    started_at: datetime | None
    finished_at: datetime | None
    applied_at: datetime | None


class DecompositionResult(BaseModel):
    job_id: str
    status: AIJobStatus
    draft: DecompositionDraft | None = None


class ApplyDecompositionResponse(BaseModel):
    job_id: str
    project_id: str
    created_tasks: int
    root_task_ids: list[str]
    message: str
