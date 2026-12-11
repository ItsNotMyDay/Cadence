from datetime import datetime, timedelta, timezone

from sqlalchemy.ext.asyncio import AsyncSession

from app.core.config import settings
from app.core.security import create_access_token, create_refresh_token, hash_refresh_token
from app.models.user import AuthSession, User


def utc_now() -> datetime:
    return datetime.now(timezone.utc)


async def issue_token_pair(db: AsyncSession, user: User) -> dict[str, object]:
    refresh_token = create_refresh_token()
    session = AuthSession(
        user_id=user.id,
        token_hash=hash_refresh_token(refresh_token),
        expires_at=utc_now() + timedelta(days=settings.refresh_token_expire_days),
    )
    db.add(session)
    await db.commit()
    return {
        "access_token": create_access_token(user.id),
        "refresh_token": refresh_token,
        "token_type": "bearer",
        "user": user,
    }
