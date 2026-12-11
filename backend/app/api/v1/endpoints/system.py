from fastapi import APIRouter, Depends

from app.api.v1.dependencies import get_current_user
from app.integrations.llm import StrataClient
from app.models.user import User
from app.schemas.llm import StrataStatus

router = APIRouter(prefix="/system", tags=["system"])


@router.get("/llm", response_model=StrataStatus)
async def get_llm_status(
    _current_user: User = Depends(get_current_user),
) -> dict:
    return await StrataClient().status()
