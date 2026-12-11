import uuid
from datetime import date, time

from sqlalchemy import CheckConstraint, Date, ForeignKey, Index, Integer, String, Text, Time
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base, TimestampMixin


class CalendarTask(TimestampMixin, Base):
    """A standalone personal task reserved directly on a calendar date."""

    __tablename__ = "calendar_tasks"
    __table_args__ = (
        CheckConstraint(
            "status IN ('todo', 'done', 'skipped')",
            name="ck_calendar_task_status",
        ),
        Index("ix_calendar_tasks_user_date", "user_id", "scheduled_date"),
    )

    id: Mapped[str] = mapped_column(
        String(36), primary_key=True, default=lambda: str(uuid.uuid4())
    )
    user_id: Mapped[str] = mapped_column(
        String(36), ForeignKey("users.id", ondelete="CASCADE"), nullable=False
    )
    title: Mapped[str] = mapped_column(String(200), nullable=False)
    description: Mapped[str | None] = mapped_column(Text)
    scheduled_date: Mapped[date] = mapped_column(Date, nullable=False)
    estimate_minutes: Mapped[int | None] = mapped_column(Integer)
    scheduled_time: Mapped[time | None] = mapped_column(Time)
    status: Mapped[str] = mapped_column(String(20), default="todo", nullable=False)
