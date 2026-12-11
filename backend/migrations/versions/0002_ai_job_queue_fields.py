"""Add scheduling and apply fields to AI jobs.

Revision ID: 0002_ai_job_queue
Revises: 0001_initial
"""

from alembic import op
import sqlalchemy as sa

revision = "0002_ai_job_queue"
down_revision = "0001_initial"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column(
        "ai_jobs",
        sa.Column("available_at", sa.DateTime(timezone=True), nullable=True),
    )
    op.add_column(
        "ai_jobs",
        sa.Column("applied_at", sa.DateTime(timezone=True), nullable=True),
    )
    op.execute(
        "UPDATE ai_jobs SET available_at = created_at WHERE available_at IS NULL"
    )
    with op.batch_alter_table("ai_jobs") as batch_op:
        batch_op.alter_column(
            "available_at",
            existing_type=sa.DateTime(timezone=True),
            nullable=False,
        )
        batch_op.drop_index("ix_ai_jobs_queue")
        batch_op.create_index(
            "ix_ai_jobs_queue",
            ["status", "available_at", "created_at"],
        )


def downgrade() -> None:
    with op.batch_alter_table("ai_jobs") as batch_op:
        batch_op.drop_index("ix_ai_jobs_queue")
        batch_op.create_index("ix_ai_jobs_queue", ["status", "created_at"])
        batch_op.drop_column("applied_at")
        batch_op.drop_column("available_at")
