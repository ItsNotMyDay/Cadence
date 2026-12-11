import pytest
from httpx import AsyncClient
from sqlalchemy import select

from app.core.security import hash_password
from app.models.ai_job import AIJob
from app.models.project import Project
from app.models.task import TaskDependency
from app.models.user import User


@pytest.mark.asyncio
async def test_decomposition_job_is_queued_and_user_scoped(
    client: AsyncClient,
    db_session,
):
    owner = User(
        username="ai-owner",
        display_name="AI Owner",
        password_hash=hash_password("owner-password-123"),
    )
    other = User(
        username="ai-other",
        display_name="AI Other",
        password_hash=hash_password("other-password-123"),
    )
    db_session.add_all([owner, other])
    await db_session.flush()
    project = Project(user_id=owner.id, title="Write a visual novel")
    db_session.add(project)
    await db_session.commit()

    owner_login = await client.post(
        "/api/v1/auth/login",
        json={"username": owner.username, "password": "owner-password-123"},
    )
    other_login = await client.post(
        "/api/v1/auth/login",
        json={"username": other.username, "password": "other-password-123"},
    )
    owner_headers = {"Authorization": f"Bearer {owner_login.json()['access_token']}"}
    other_headers = {"Authorization": f"Bearer {other_login.json()['access_token']}"}

    response = await client.post(
        f"/api/v1/projects/{project.id}/ai/decomposition-jobs",
        headers=owner_headers,
        json={"additional_context": "Keep the first milestone small."},
    )
    assert response.status_code == 202
    job = response.json()
    assert job["status"] == "queued"
    assert job["project_id"] == project.id
    assert job["attempt_count"] == 0

    owner_get = await client.get(f"/api/v1/ai/jobs/{job['id']}", headers=owner_headers)
    other_get = await client.get(f"/api/v1/ai/jobs/{job['id']}", headers=other_headers)
    assert owner_get.status_code == 200
    assert other_get.status_code == 404


@pytest.mark.asyncio
async def test_user_confirmation_applies_task_tree_once(
    client: AsyncClient,
    db_session,
):
    user = User(
        username="apply-owner",
        display_name="Apply Owner",
        password_hash=hash_password("apply-password-123"),
    )
    db_session.add(user)
    await db_session.flush()
    project = Project(user_id=user.id, title="Approved project")
    db_session.add(project)
    await db_session.flush()

    draft = {
        "summary": "A small approved task tree.",
        "assumptions": [],
        "tasks": [
            {
                "task_key": "phase",
                "title": "Prepare the first milestone",
                "description": "Group the first milestone tasks.",
                "estimate_minutes": 90,
                "priority": 4,
                "depends_on": [],
                "children": [
                    {
                        "task_key": "design",
                        "title": "Sketch the first screen",
                        "description": "Create a rough layout for the first screen.",
                        "estimate_minutes": 30,
                        "priority": 4,
                        "depends_on": [],
                        "children": [],
                    },
                    {
                        "task_key": "review",
                        "title": "Review the screen layout",
                        "description": "Check the layout and adjust its hierarchy.",
                        "estimate_minutes": 20,
                        "priority": 3,
                        "depends_on": ["design"],
                        "children": [],
                    },
                ],
            }
        ],
    }
    job = AIJob(
        user_id=user.id,
        project_id=project.id,
        job_type="decompose_project",
        status="succeeded",
        input_json={"project": {"title": project.title}},
        result_json=draft,
    )
    db_session.add(job)
    await db_session.commit()

    login = await client.post(
        "/api/v1/auth/login",
        json={"username": user.username, "password": "apply-password-123"},
    )
    headers = {"Authorization": f"Bearer {login.json()['access_token']}"}

    applied = await client.post(f"/api/v1/ai/jobs/{job.id}/apply", headers=headers)
    assert applied.status_code == 200
    assert applied.json()["created_tasks"] == 3
    assert len(applied.json()["root_task_ids"]) == 1

    tasks_response = await client.get(
        f"/api/v1/projects/{project.id}/tasks",
        headers=headers,
    )
    assert tasks_response.status_code == 200
    assert len(tasks_response.json()) == 3

    dependencies = await db_session.scalars(
        select(TaskDependency).where(TaskDependency.project_id == project.id)
    )
    assert len(list(dependencies.all())) == 1

    repeated = await client.post(f"/api/v1/ai/jobs/{job.id}/apply", headers=headers)
    assert repeated.status_code == 409
