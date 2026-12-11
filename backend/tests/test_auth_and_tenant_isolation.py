import pytest
from httpx import AsyncClient

from app.core.security import hash_password
from app.models.user import User


@pytest.mark.asyncio
async def test_login_refresh_and_project_tenant_isolation(
    client: AsyncClient,
    db_session,
):
    first_user = User(
        username="first-user",
        display_name="First",
        password_hash=hash_password("first-password-123"),
    )
    second_user = User(
        username="second-user",
        display_name="Second",
        password_hash=hash_password("second-password-123"),
    )
    db_session.add_all([first_user, second_user])
    await db_session.commit()

    first_login = await client.post(
        "/api/v1/auth/login",
        json={"username": "FIRST-USER", "password": "first-password-123"},
    )
    second_login = await client.post(
        "/api/v1/auth/login",
        json={"username": "second-user", "password": "second-password-123"},
    )
    assert first_login.status_code == 200
    assert second_login.status_code == 200

    first_tokens = first_login.json()
    first_headers = {"Authorization": f"Bearer {first_tokens['access_token']}"}
    project_response = await client.post(
        "/api/v1/projects",
        headers=first_headers,
        json={"title": "Private project"},
    )
    assert project_response.status_code == 201
    project_id = project_response.json()["id"]

    second_headers = {
        "Authorization": f"Bearer {second_login.json()['access_token']}"
    }
    second_list = await client.get("/api/v1/projects", headers=second_headers)
    second_get = await client.get(
        f"/api/v1/projects/{project_id}",
        headers=second_headers,
    )
    assert second_list.status_code == 200
    assert second_list.json() == []
    assert second_get.status_code == 404

    refresh_response = await client.post(
        "/api/v1/auth/refresh",
        json={"refresh_token": first_tokens["refresh_token"]},
    )
    assert refresh_response.status_code == 200
    assert refresh_response.json()["refresh_token"] != first_tokens["refresh_token"]

    replay_response = await client.post(
        "/api/v1/auth/refresh",
        json={"refresh_token": first_tokens["refresh_token"]},
    )
    assert replay_response.status_code == 401
