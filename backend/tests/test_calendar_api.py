from datetime import date

import pytest
from httpx import AsyncClient

from app.core.security import hash_password
from app.models.calendar import CalendarTask
from app.models.project import Project
from app.models.task import Task
from app.models.user import User, UserPreference


async def _login(client: AsyncClient, user: User) -> dict[str, str]:
    response = await client.post(
        "/api/v1/auth/login",
        json={"username": user.username, "password": "calendar-test-password"},
    )
    assert response.status_code == 200
    return {"Authorization": f"Bearer {response.json()['access_token']}"}


@pytest.mark.asyncio
async def test_calendar_personal_task_and_project_task_dates(client: AsyncClient, db_session):
    user = User(
        username="calendar-owner",
        display_name="Calendar Owner",
        password_hash=hash_password("calendar-test-password"),
        timezone="Europe/Amsterdam",
    )
    db_session.add(user)
    await db_session.flush()

    project = Project(
        user_id=user.id,
        title="Project with dates",
        start_date=date(2026, 12, 14),
        target_date=date(2026, 12, 25),
    )
    db_session.add(project)
    await db_session.flush()

    task = Task(
        user_id=user.id,
        project_id=project.id,
        title="Task with dates",
        start_date=date(2026, 12, 15),
        due_date=date(2026, 12, 20),
        estimate_minutes=45,
    )
    db_session.add(task)
    await db_session.commit()
    headers = await _login(client, user)

    project_response = await client.get(f"/api/v1/projects/{project.id}", headers=headers)
    assert project_response.status_code == 200
    assert project_response.json()["start_date"] == "2026-12-14"
    assert project_response.json()["target_date"] == "2026-12-25"

    task_response = await client.get(
        f"/api/v1/projects/{project.id}/tasks",
        headers=headers,
    )
    assert task_response.status_code == 200
    assert task_response.json()[0]["start_date"] == "2026-12-15"
    assert task_response.json()[0]["due_date"] == "2026-12-20"
    assert task_response.json()[0]["scheduled_time"] is None

    timed_task = await client.post(
        f"/api/v1/projects/{project.id}/tasks",
        headers=headers,
        json={"title": "Call at a fixed time", "scheduled_time": "10:15"},
    )
    assert timed_task.status_code == 201
    assert timed_task.json()["scheduled_time"] == "10:15:00"

    invalid_project = await client.post(
        "/api/v1/projects",
        headers=headers,
        json={
            "title": "Invalid dates",
            "start_date": "2026-12-20",
            "target_date": "2026-12-10",
        },
    )
    assert invalid_project.status_code == 422

    personal_response = await client.post(
        "/api/v1/calendar/tasks",
        headers=headers,
        json={
            "title": "Buy groceries",
            "description": "On the way home",
            "scheduled_date": "2026-12-14",
            "scheduled_time": "18:30",
        },
    )
    assert personal_response.status_code == 201
    assert personal_response.json()["estimate_minutes"] is None
    assert personal_response.json()["scheduled_time"] == "18:30:00"
    personal_task_id = personal_response.json()["id"]

    calendar_response = await client.get(
        "/api/v1/calendar?start_date=2026-12-14&days=7",
        headers=headers,
    )
    assert calendar_response.status_code == 200
    monday = calendar_response.json()["days"][0]
    assert monday["planned_minutes"] == 0
    assert monday["items"][0]["kind"] == "personal_task"
    assert monday["items"][0]["title"] == "Buy groceries"
    assert monday["items"][0]["scheduled_time"] == "18:30:00"

    completed = await client.patch(
        f"/api/v1/calendar/tasks/{personal_task_id}",
        headers=headers,
        json={"status": "done"},
    )
    assert completed.status_code == 200
    assert completed.json()["status"] == "done"


@pytest.mark.asyncio
async def test_personal_calendar_time_is_reserved_during_plan_generation(
    client: AsyncClient,
    db_session,
):
    user = User(
        username="calendar-planner",
        display_name="Calendar Planner",
        password_hash=hash_password("calendar-test-password"),
        timezone="Europe/Amsterdam",
    )
    db_session.add(user)
    await db_session.flush()

    project = Project(
        user_id=user.id,
        title="Work project",
        start_date=date(2026, 12, 14),
        target_date=date(2026, 12, 18),
    )
    db_session.add(project)
    db_session.add(
        UserPreference(
            user_id=user.id,
            daily_capacity_minutes=100,
            working_days=["mon"],
            preferred_break_minutes=10,
        )
    )
    await db_session.flush()

    db_session.add(
        Task(
            user_id=user.id,
            project_id=project.id,
            title="Prepare deliverable",
            estimate_minutes=80,
            priority=3,
        )
    )
    db_session.add(
        CalendarTask(
            user_id=user.id,
            title="Personal appointment",
            scheduled_date=date(2026, 12, 14),
            estimate_minutes=30,
        )
    )
    await db_session.commit()
    headers = await _login(client, user)

    response = await client.post(
        "/api/v1/planning/generate",
        headers=headers,
        json={
            "start_date": "2026-12-14",
            "days": 1,
            "buffer_percent": 20,
        },
    )
    assert response.status_code == 200
    monday = response.json()["days"][0]
    assert monday["reserved_minutes"] == 30
    assert monday["planned_minutes"] == 50
    assert monday["free_minutes"] == 0

    calendar = await client.get(
        "/api/v1/calendar?start_date=2026-12-14&days=1",
        headers=headers,
    )
    assert calendar.status_code == 200
    assert calendar.json()["days"][0]["planned_minutes"] == 80
    assert len(calendar.json()["days"][0]["items"]) == 2
