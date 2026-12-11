from datetime import date

import pytest
from httpx import AsyncClient

from app.core.security import hash_password
from app.models.project import Project
from app.models.task import Task, TaskDependency
from app.models.user import User, UserPreference


@pytest.mark.asyncio
async def test_generate_and_read_plan_respects_user_capacity_dependencies_and_workdays(
    client: AsyncClient,
    db_session,
):
    user = User(
        username="planner-owner",
        display_name="Planner Owner",
        password_hash=hash_password("planner-password-123"),
        timezone="Europe/Amsterdam",
    )
    db_session.add(user)
    await db_session.flush()
    project = Project(
        user_id=user.id,
        title="Launch Cadence",
        target_date=date(2026, 12, 31),
    )
    db_session.add(project)
    db_session.add(
        UserPreference(
            user_id=user.id,
            daily_capacity_minutes=60,
            working_days=["mon", "tue"],
            preferred_break_minutes=10,
        )
    )
    await db_session.flush()

    first = Task(
        user_id=user.id,
        project_id=project.id,
        title="Prepare release",
        estimate_minutes=40,
        priority=3,
        position=0,
    )
    second = Task(
        user_id=user.id,
        project_id=project.id,
        title="Publish release",
        estimate_minutes=30,
        priority=5,
        position=1,
    )
    db_session.add_all([first, second])
    await db_session.flush()
    db_session.add(
        TaskDependency(
            user_id=user.id,
            project_id=project.id,
            task_id=second.id,
            depends_on_task_id=first.id,
        )
    )
    await db_session.commit()

    login = await client.post(
        "/api/v1/auth/login",
        json={"username": user.username, "password": "planner-password-123"},
    )
    headers = {"Authorization": f"Bearer {login.json()['access_token']}"}

    response = await client.post(
        "/api/v1/planning/generate",
        headers=headers,
        json={
            "start_date": "2026-12-14",
            "days": 3,
            "buffer_percent": 20,
        },
    )
    assert response.status_code == 200
    generated = response.json()
    assert generated["buffer_percent"] == 20
    assert generated["scheduled_minutes"] == 70
    assert [day["planned_minutes"] for day in generated["days"]] == [48, 22, 0]
    assert [item["task_id"] for item in generated["days"][0]["items"]] == [
        first.id,
        second.id,
    ]
    assert generated["days"][0]["buffer_minutes"] == 12
    assert generated["days"][2]["items"] == []

    read_response = await client.get(
        "/api/v1/planning?start_date=2026-12-14&days=3",
        headers=headers,
    )
    assert read_response.status_code == 200
    stored = read_response.json()
    assert stored["scheduled_minutes"] == 70
    assert stored["days"][0]["items"][0]["task_title"] == "Prepare release"

    repeated = await client.post(
        "/api/v1/planning/generate",
        headers=headers,
        json={
            "start_date": "2026-12-14",
            "days": 3,
            "buffer_percent": 20,
        },
    )
    assert repeated.status_code == 200
    assert repeated.json()["scheduled_minutes"] == 70


@pytest.mark.asyncio
async def test_planning_endpoints_are_user_scoped(client: AsyncClient, db_session):
    user = User(
        username="planner-private",
        display_name="Planner Private",
        password_hash=hash_password("planner-password-123"),
    )
    db_session.add(user)
    await db_session.commit()
    login = await client.post(
        "/api/v1/auth/login",
        json={"username": user.username, "password": "planner-password-123"},
    )
    headers = {"Authorization": f"Bearer {login.json()['access_token']}"}

    response = await client.post(
        "/api/v1/planning/generate",
        headers=headers,
        json={"start_date": "2026-12-14", "days": 2},
    )
    assert response.status_code == 200
    assert response.json()["scheduled_minutes"] == 0
