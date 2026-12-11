import uuid
from datetime import date

from sqlalchemy import (
    CheckConstraint,
    Date,
    ForeignKey,
    ForeignKeyConstraint,
    Index,
    Integer,
    String,
    Text,
    UniqueConstraint,
)
from sqlalchemy.orm import Mapped, mapped_column

from app.models.base import Base, TimestampMixin


class DailyPlan(TimestampMixin, Base):
    __tablename__ = "daily_plans"
    __table_args__ = (
        UniqueConstraint("user_id", "id", name="uq_daily_plans_user_id_id"),
        UniqueConstraint("user_id", "plan_date", name="uq_daily_plans_user_date"),
        CheckConstraint("capacity_minutes >= 0", name="ck_daily_plan_capacity"),
        CheckConstraint(
            "buffer_minutes >= 0 AND buffer_minutes <= capacity_minutes",
            name="ck_daily_plan_buffer",
        ),
        Index("ix_daily_plans_user_date", "user_id", "plan_date"),
    )

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=lambda: str(uuid.uuid4()))
    user_id: Mapped[str] = mapped_column(
        String(36), ForeignKey("users.id", ondelete="CASCADE"), nullable=False
    )
    plan_date: Mapped[date] = mapped_column(Date, nullable=False)
    capacity_minutes: Mapped[int] = mapped_column(Integer, default=90, nullable=False)
    buffer_minutes: Mapped[int] = mapped_column(Integer, default=0, nullable=False)
    note: Mapped[str | None] = mapped_column(Text)


class DailyPlanItem(TimestampMixin, Base):
    __tablename__ = "daily_plan_items"
    __table_args__ = (
        ForeignKeyConstraint(
            ["user_id", "daily_plan_id"],
            ["daily_plans.user_id", "daily_plans.id"],
            ondelete="CASCADE",
            name="fk_daily_plan_items_plan",
        ),
        ForeignKeyConstraint(
            ["user_id", "task_id"],
            ["tasks.user_id", "tasks.id"],
            ondelete="CASCADE",
            name="fk_daily_plan_items_task",
        ),
        UniqueConstraint("user_id", "daily_plan_id", "task_id", name="uq_daily_plan_task"),
        CheckConstraint("planned_minutes > 0", name="ck_daily_plan_item_minutes"),
        CheckConstraint(
            "status IN ('planned', 'in_progress', 'done', 'skipped')",
            name="ck_daily_plan_item_status",
        ),
        Index("ix_daily_plan_items_plan_position", "user_id", "daily_plan_id", "position"),
    )

    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=lambda: str(uuid.uuid4()))
    user_id: Mapped[str] = mapped_column(String(36), nullable=False)
    daily_plan_id: Mapped[str] = mapped_column(String(36), nullable=False)
    task_id: Mapped[str] = mapped_column(String(36), nullable=False)
    planned_minutes: Mapped[int] = mapped_column(Integer, nullable=False)
    position: Mapped[int] = mapped_column(Integer, default=0, nullable=False)
    status: Mapped[str] = mapped_column(String(20), default="planned", nullable=False)
