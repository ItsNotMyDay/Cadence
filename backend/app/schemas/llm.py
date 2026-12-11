from pydantic import BaseModel


class StrataStatus(BaseModel):
    available: bool
    base_url: str
    configured_model: str
    loaded_models: list[str]
    message: str
