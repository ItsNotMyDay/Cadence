import uuid
from datetime import date, datetime, time

from sqlalchemy import (
    CheckConstraint,
    Date,
    DateTime,
    Time,
    ForeignKeyConstraint,
    Index,
    Integer,
    String,
    Text,
    UniqueConstraint,
)
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base, TimestampMixin, utc_now


class Task(TimestampMixin, Base):
    __tablename__ = "tasks"
    __table_args__ = (
        UniqueConstraint("user_id", "id", name="uq_tasks_user_id_id"),
        UniqueConstraint("user_id", "project_id", "id", name="uq_tasks_user_project_id"),
        ForeignKeyConstraint(
            ["user_id", "project_id"],
            ["projects.user_id", "projects.id"],
            ondelete="CASCADE",
            name="fk_tasks_user_project",
        ),
        ForeignKeyConstraint(
            ["user_id", "project_id", "parent_task_id"],
            ["tasks.user_id", "tasks.project_id", "tasks.id"],
            ondelete="CASCADE",
            name="fk_tasks_parent",
        ),
        CheckConstraint(
            "status IN ('todo', 'in_progress', 'done', 'cancelled')",
            name="ck_tasks_status",
        ),
        CheckConstraint("priority BETWEEN 1 AND 5", name="ck_tasks_priority"),
        CheckConstraint("estimate_minutes IS NULL OR estimate_minutes > 0", name="ck_tasks_estimate"),
        Index("ix_tasks_user_project", "user_id", "project_id"),
        Index("ix_tasks_parent", "user_id", "project_id", "parent_task_id"),
        Index("ix_tasks_user_status", "user_id", "status"),
    )

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=lambda: str(uuid.uuid4()))
    user_id: Mapped[str] = mapped_column(String(36), nullable=False)
    project_id: Mapped[str] = mapped_column(String(36), nullable=False)
    parent_task_id: Mapped[str | None] = mapped_column(String(36))
    title: Mapped[str] = mapped_column(String(200), nullable=False)
    description: Mapped[str | None] = mapped_column(Text)
    estimate_minutes: Mapped[int | None] = mapped_column(Integer)
    start_date: Mapped[date | None] = mapped_column(Date)
    due_date: Mapped[date | None] = mapped_column(Date)
    scheduled_time: Mapped[time | None] = mapped_column(Time)
    priority: Mapped[int] = mapped_column(Integer, default=3, nullable=False)
    position: Mapped[int] = mapped_column(Integer, default=0, nullable=False)
    status: Mapped[str] = mapped_column(String(20), default="todo", nullable=False)
    completed_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=utc_now, nullable=False
    )
    updated_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=utc_now, onupdate=utc_now, nullable=False
    )


class TaskDependency(Base):
    __tablename__ = "task_dependencies"
    __table_args__ = (
        ForeignKeyConstraint(
            ["user_id", "project_id", "task_id"],
            ["tasks.user_id", "tasks.project_id", "tasks.id"],
            ondelete="CASCADE",
            name="fk_task_dependencies_task",
        ),
        ForeignKeyConstraint(
            ["user_id", "project_id", "depends_on_task_id"],
            ["tasks.user_id", "tasks.project_id", "tasks.id"],
            ondelete="CASCADE",
            name="fk_task_dependencies_prerequisite",
        ),
        UniqueConstraint(
            "user_id", "project_id", "task_id", "depends_on_task_id",
            name="uq_task_dependency",
        ),
        CheckConstraint("task_id <> depends_on_task_id", name="ck_task_dependency_not_self"),
        Index("ix_task_dependencies_task", "user_id", "task_id"),
    )

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=lambda: str(uuid.uuid4()))
    user_id: Mapped[str] = mapped_column(String(36), nullable=False)
    project_id: Mapped[str] = mapped_column(String(36), nullable=False)
    task_id: Mapped[str] = mapped_column(String(36), nullable=False)
    depends_on_task_id: Mapped[str] = mapped_column(String(36), nullable=False)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=utc_now, nullable=False
    )
