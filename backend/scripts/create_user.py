import asyncio
from getpass import getpass
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from sqlalchemy import select

from app.core.security import hash_password
from app.db.session import async_session_factory
from app.models.user import User, UserPreference


async def create_user() -> None:
    username = input("Username: ").strip().lower()
    if len(username) < 3 or len(username) > 64:
        raise SystemExit("Username must contain between 3 and 64 characters.")

    display_name = input("Display name: ").strip() or username
    timezone_name = input("IANA timezone [UTC]: ").strip() or "UTC"
    try:
        ZoneInfo(timezone_name)
    except ZoneInfoNotFoundError:
        raise SystemExit("Unknown IANA timezone. Example: Europe/Amsterdam.") from None

    password = getpass("Password (at least 10 characters): ")
    confirmation = getpass("Repeat password: ")
    if len(password) < 10:
        raise SystemExit("Password must contain at least 10 characters.")
    if password != confirmation:
        raise SystemExit("Passwords do not match.")

    async with async_session_factory() as session:
        existing = await session.scalar(select(User).where(User.username == username))
        if existing is not None:
            raise SystemExit("A user with this username already exists.")

        user = User(
            username=username,
            display_name=display_name,
            timezone=timezone_name,
            password_hash=hash_password(password),
        )
        session.add(user)
        await session.flush()
        session.add(UserPreference(user_id=user.id))
        await session.commit()

    print(f"Created user '{username}'.")


if __name__ == "__main__":
    asyncio.run(create_user())
