"""Initial Cadence database schema.

Revision ID: 0001_initial
Revises:
"""

from alembic import op
import sqlalchemy as sa

revision = "0001_initial"
down_revision = None
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "users",
        sa.Column("id", sa.String(length=36), primary_key=True),
        sa.Column("username", sa.String(length=64), nullable=False),
        sa.Column("display_name", sa.String(length=100), nullable=False),
        sa.Column("password_hash", sa.String(length=255), nullable=False),
        sa.Column("timezone", sa.String(length=64), nullable=False),
        sa.Column("is_active", sa.Boolean(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
    )
    op.create_index("ix_users_username", "users", ["username"], unique=True)
    op.create_index("ix_users_is_active", "users", ["is_active"])

    op.create_table(
        "projects",
        sa.Column("id", sa.String(length=36), primary_key=True),
        sa.Column("user_id", sa.String(length=36), sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False),
        sa.Column("title", sa.String(length=160), nullable=False),
        sa.Column("description", sa.Text(), nullable=True),
        sa.Column("target_date", sa.Date(), nullable=True),
        sa.Column("status", sa.String(length=20), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.UniqueConstraint("user_id", "id", name="uq_projects_user_id_id"),
    )
    op.create_index("ix_projects_user_status", "projects", ["user_id", "status"])
    op.create_index("ix_projects_user_created", "projects", ["user_id", "created_at"])

    op.create_table(
        "tasks",
        sa.Column("id", sa.String(length=36), primary_key=True),
        sa.Column("user_id", sa.String(length=36), nullable=False),
        sa.Column("project_id", sa.String(length=36), nullable=False),
        sa.Column("parent_task_id", sa.String(length=36), nullable=True),
        sa.Column("title", sa.String(length=200), nullable=False),
        sa.Column("description", sa.Text(), nullable=True),
        sa.Column("estimate_minutes", sa.Integer(), nullable=True),
        sa.Column("priority", sa.Integer(), nullable=False),
        sa.Column("position", sa.Integer(), nullable=False),
        sa.Column("status", sa.String(length=20), nullable=False),
        sa.Column("completed_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.ForeignKeyConstraint(
            ["user_id", "project_id"],
            ["projects.user_id", "projects.id"],
            ondelete="CASCADE",
            name="fk_tasks_user_project",
        ),
        sa.ForeignKeyConstraint(
            ["user_id", "project_id", "parent_task_id"],
            ["tasks.user_id", "tasks.project_id", "tasks.id"],
            ondelete="CASCADE",
            name="fk_tasks_parent",
        ),
        sa.UniqueConstraint("user_id", "id", name="uq_tasks_user_id_id"),
        sa.UniqueConstraint("user_id", "project_id", "id", name="uq_tasks_user_project_id"),
        sa.CheckConstraint(
            "status IN ('todo', 'in_progress', 'done', 'cancelled')",
            name="ck_tasks_status",
        ),
        sa.CheckConstraint("priority BETWEEN 1 AND 5", name="ck_tasks_priority"),
        sa.CheckConstraint(
            "estimate_minutes IS NULL OR estimate_minutes > 0",
            name="ck_tasks_estimate",
        ),
    )
    op.create_index("ix_tasks_user_project", "tasks", ["user_id", "project_id"])
    op.create_index("ix_tasks_parent", "tasks", ["user_id", "project_id", "parent_task_id"])
    op.create_index("ix_tasks_user_status", "tasks", ["user_id", "status"])

    op.create_table(
        "task_dependencies",
        sa.Column("id", sa.String(length=36), primary_key=True),
        sa.Column("user_id", sa.String(length=36), nullable=False),
        sa.Column("project_id", sa.String(length=36), nullable=False),
        sa.Column("task_id", sa.String(length=36), nullable=False),
        sa.Column("depends_on_task_id", sa.String(length=36), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.ForeignKeyConstraint(
            ["user_id", "project_id", "task_id"],
            ["tasks.user_id", "tasks.project_id", "tasks.id"],
            ondelete="CASCADE",
            name="fk_task_dependencies_task",
        ),
        sa.ForeignKeyConstraint(
            ["user_id", "project_id", "depends_on_task_id"],
            ["tasks.user_id", "tasks.project_id", "tasks.id"],
            ondelete="CASCADE",
            name="fk_task_dependencies_prerequisite",
        ),
        sa.UniqueConstraint(
            "user_id", "project_id", "task_id", "depends_on_task_id",
            name="uq_task_dependency",
        ),
        sa.CheckConstraint("task_id <> depends_on_task_id", name="ck_task_dependency_not_self"),
    )
    op.create_index("ix_task_dependencies_task", "task_dependencies", ["user_id", "task_id"])

    op.create_table(
        "daily_plans",
        sa.Column("id", sa.String(length=36), primary_key=True),
        sa.Column("user_id", sa.String(length=36), sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False),
        sa.Column("plan_date", sa.Date(), nullable=False),
        sa.Column("capacity_minutes", sa.Integer(), nullable=False),
        sa.Column("note", sa.Text(), nullable=True),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.UniqueConstraint("user_id", "id", name="uq_daily_plans_user_id_id"),
        sa.UniqueConstraint("user_id", "plan_date", name="uq_daily_plans_user_date"),
        sa.CheckConstraint("capacity_minutes >= 0", name="ck_daily_plan_capacity"),
    )
    op.create_index("ix_daily_plans_user_date", "daily_plans", ["user_id", "plan_date"])

    op.create_table(
        "daily_plan_items",
        sa.Column("id", sa.String(length=36), primary_key=True),
        sa.Column("user_id", sa.String(length=36), nullable=False),
        sa.Column("daily_plan_id", sa.String(length=36), nullable=False),
        sa.Column("task_id", sa.String(length=36), nullable=False),
        sa.Column("planned_minutes", sa.Integer(), nullable=False),
        sa.Column("position", sa.Integer(), nullable=False),
        sa.Column("status", sa.String(length=20), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.ForeignKeyConstraint(
            ["user_id", "daily_plan_id"],
            ["daily_plans.user_id", "daily_plans.id"],
            ondelete="CASCADE",
            name="fk_daily_plan_items_plan",
        ),
        sa.ForeignKeyConstraint(
            ["user_id", "task_id"],
            ["tasks.user_id", "tasks.id"],
            ondelete="CASCADE",
            name="fk_daily_plan_items_task",
        ),
        sa.UniqueConstraint("user_id", "daily_plan_id", "task_id", name="uq_daily_plan_task"),
        sa.CheckConstraint("planned_minutes > 0", name="ck_daily_plan_item_minutes"),
        sa.CheckConstraint(
            "status IN ('planned', 'in_progress', 'done', 'skipped')",
            name="ck_daily_plan_item_status",
        ),
    )
    op.create_index(
        "ix_daily_plan_items_plan_position",
        "daily_plan_items",
        ["user_id", "daily_plan_id", "position"],
    )

    op.create_table(
        "ai_jobs",
        sa.Column("id", sa.String(length=36), primary_key=True),
        sa.Column("user_id", sa.String(length=36), sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False),
        sa.Column("project_id", sa.String(length=36), nullable=True),
        sa.Column("job_type", sa.String(length=40), nullable=False),
        sa.Column("status", sa.String(length=20), nullable=False),
        sa.Column("input_json", sa.JSON(), nullable=False),
        sa.Column("result_json", sa.JSON(), nullable=True),
        sa.Column("error_code", sa.String(length=60), nullable=True),
        sa.Column("error_message", sa.Text(), nullable=True),
        sa.Column("attempt_count", sa.Integer(), nullable=False),
        sa.Column("max_attempts", sa.Integer(), nullable=False),
        sa.Column("locked_by", sa.String(length=100), nullable=True),
        sa.Column("lease_expires_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("started_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("finished_at", sa.DateTime(timezone=True), nullable=True),
        sa.ForeignKeyConstraint(
            ["user_id", "project_id"],
            ["projects.user_id", "projects.id"],
            ondelete="CASCADE",
            name="fk_ai_jobs_user_project",
        ),
        sa.CheckConstraint(
            "status IN ('queued', 'running', 'succeeded', 'failed', 'cancelled')",
            name="ck_ai_jobs_status",
        ),
        sa.CheckConstraint("attempt_count >= 0", name="ck_ai_jobs_attempt_count"),
        sa.CheckConstraint("max_attempts > 0", name="ck_ai_jobs_max_attempts"),
    )
    op.create_index("ix_ai_jobs_queue", "ai_jobs", ["status", "created_at"])
    op.create_index("ix_ai_jobs_user_created", "ai_jobs", ["user_id", "created_at"])
    op.create_index("ix_ai_jobs_lease", "ai_jobs", ["status", "lease_expires_at"])

    op.create_table(
        "auth_sessions",
        sa.Column("id", sa.String(length=36), primary_key=True),
        sa.Column("user_id", sa.String(length=36), sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False),
        sa.Column("token_hash", sa.String(length=64), nullable=False, unique=True),
        sa.Column("expires_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("revoked_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("user_agent", sa.String(length=255), nullable=True),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
    )
    op.create_index("ix_auth_sessions_user_id", "auth_sessions", ["user_id"])
    op.create_index("ix_auth_sessions_expires_at", "auth_sessions", ["expires_at"])

    op.create_table(
        "user_preferences",
        sa.Column("user_id", sa.String(length=36), sa.ForeignKey("users.id", ondelete="CASCADE"), primary_key=True),
        sa.Column("daily_capacity_minutes", sa.Integer(), nullable=False),
        sa.Column("working_days", sa.JSON(), nullable=False),
        sa.Column("preferred_break_minutes", sa.Integer(), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
    )


def downgrade() -> None:
    op.drop_table("user_preferences")
    op.drop_index("ix_auth_sessions_expires_at", table_name="auth_sessions")
    op.drop_index("ix_auth_sessions_user_id", table_name="auth_sessions")
    op.drop_table("auth_sessions")
    op.drop_index("ix_ai_jobs_lease", table_name="ai_jobs")
    op.drop_index("ix_ai_jobs_user_created", table_name="ai_jobs")
    op.drop_index("ix_ai_jobs_queue", table_name="ai_jobs")
    op.drop_table("ai_jobs")
    op.drop_index("ix_daily_plan_items_plan_position", table_name="daily_plan_items")
    op.drop_table("daily_plan_items")
    op.drop_index("ix_daily_plans_user_date", table_name="daily_plans")
    op.drop_table("daily_plans")
    op.drop_index("ix_task_dependencies_task", table_name="task_dependencies")
    op.drop_table("task_dependencies")
    op.drop_index("ix_tasks_user_status", table_name="tasks")
    op.drop_index("ix_tasks_parent", table_name="tasks")
    op.drop_index("ix_tasks_user_project", table_name="tasks")
    op.drop_table("tasks")
    op.drop_index("ix_projects_user_created", table_name="projects")
    op.drop_index("ix_projects_user_status", table_name="projects")
    op.drop_table("projects")
    op.drop_index("ix_users_is_active", table_name="users")
    op.drop_index("ix_users_username", table_name="users")
    op.drop_table("users")
