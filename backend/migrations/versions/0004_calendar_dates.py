"""Add project/task start dates and personal calendar tasks.

Revision ID: 0004_calendar_dates
Revises: 0003_planning_fields
"""

from alembic import op
import sqlalchemy as sa

revision = "0004_calendar_dates"
down_revision = "0003_planning_fields"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("projects", sa.Column("start_date", sa.Date(), nullable=True))
    op.add_column("tasks", sa.Column("start_date", sa.Date(), nullable=True))

    op.create_table(
        "calendar_tasks",
        sa.Column("id", sa.String(length=36), nullable=False),
        sa.Column("user_id", sa.String(length=36), nullable=False),
        sa.Column("title", sa.String(length=200), nullable=False),
        sa.Column("description", sa.Text(), nullable=True),
        sa.Column("scheduled_date", sa.Date(), nullable=False),
        sa.Column("estimate_minutes", sa.Integer(), nullable=False, server_default="30"),
        sa.Column("status", sa.String(length=20), nullable=False, server_default="todo"),
        sa.Column(
            "created_at",
            sa.DateTime(timezone=True),
            nullable=False,
            server_default=sa.func.current_timestamp(),
        ),
        sa.Column(
            "updated_at",
            sa.DateTime(timezone=True),
            nullable=False,
            server_default=sa.func.current_timestamp(),
        ),
        sa.CheckConstraint("estimate_minutes > 0", name="ck_calendar_task_estimate"),
        sa.CheckConstraint(
            "status IN ('todo', 'done', 'skipped')",
            name="ck_calendar_task_status",
        ),
        sa.ForeignKeyConstraint(["user_id"], ["users.id"], ondelete="CASCADE"),
        sa.PrimaryKeyConstraint("id"),
    )
    op.create_index(
        "ix_calendar_tasks_user_date",
        "calendar_tasks",
        ["user_id", "scheduled_date"],
    )


def downgrade() -> None:
    op.drop_index("ix_calendar_tasks_user_date", table_name="calendar_tasks")
    op.drop_table("calendar_tasks")
    op.drop_column("tasks", "start_date")
    op.drop_column("projects", "start_date")
