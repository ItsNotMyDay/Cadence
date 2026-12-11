"""Make personal task duration optional and add optional task time.

Revision ID: 0005_optional_task_time
Revises: 0004_calendar_dates
"""

from alembic import op
import sqlalchemy as sa

revision = "0005_optional_task_time"
down_revision = "0004_calendar_dates"
branch_labels = None
depends_on = None


def upgrade() -> None:
    with op.batch_alter_table("calendar_tasks") as batch_op:
        batch_op.drop_constraint("ck_calendar_task_estimate", type_="check")
        batch_op.alter_column(
            "estimate_minutes",
            existing_type=sa.Integer(),
            nullable=True,
            existing_server_default="30",
            server_default=None,
        )
        batch_op.add_column(sa.Column("scheduled_time", sa.Time(), nullable=True))

    op.add_column("tasks", sa.Column("scheduled_time", sa.Time(), nullable=True))


def downgrade() -> None:
    op.drop_column("tasks", "scheduled_time")
    with op.batch_alter_table("calendar_tasks") as batch_op:
        batch_op.drop_column("scheduled_time")
        batch_op.alter_column(
            "estimate_minutes",
            existing_type=sa.Integer(),
            nullable=False,
            server_default="30",
        )
        batch_op.create_check_constraint(
            "ck_calendar_task_estimate",
            "estimate_minutes > 0",
        )
