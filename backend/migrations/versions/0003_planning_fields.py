"""Add task deadlines and daily plan buffer.

Revision ID: 0003_planning_fields
Revises: 0002_ai_job_queue
"""

from alembic import op
import sqlalchemy as sa

revision = "0003_planning_fields"
down_revision = "0002_ai_job_queue"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("tasks", sa.Column("due_date", sa.Date(), nullable=True))
    op.add_column(
        "daily_plans",
        sa.Column(
            "buffer_minutes",
            sa.Integer(),
            nullable=False,
            server_default="0",
        ),
    )
    with op.batch_alter_table("daily_plans") as batch_op:
        batch_op.create_check_constraint(
            "ck_daily_plan_buffer",
            "buffer_minutes >= 0 AND buffer_minutes <= capacity_minutes",
        )


def downgrade() -> None:
    with op.batch_alter_table("daily_plans") as batch_op:
        batch_op.drop_constraint("ck_daily_plan_buffer", type_="check")
        batch_op.drop_column("buffer_minutes")
    op.drop_column("tasks", "due_date")
