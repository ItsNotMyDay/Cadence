from functools import lru_cache

from pydantic import Field, SecretStr, field_validator, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
        case_sensitive=False,
    )

    app_name: str = "Cadence API"
    app_env: str = "development"
    api_v1_prefix: str = "/api/v1"
    database_url: str = "sqlite+aiosqlite:///./data/cadence.db"

    jwt_secret_key: SecretStr = SecretStr(
        "dev-only-change-this-secret-before-deploying-cadence"
    )
    jwt_algorithm: str = "HS256"
    access_token_expire_minutes: int = 20
    refresh_token_expire_days: int = 30

    strata_base_url: str = "http://127.0.0.1:8080/v1"
    strata_api_key: SecretStr | None = None
    strata_model: str = "strata"
    strata_timeout_seconds: float = 180.0

    ai_worker_poll_interval_seconds: float = 2.0
    ai_worker_lease_seconds: int = 180
    ai_worker_heartbeat_seconds: int = 30
    ai_worker_retry_base_seconds: int = 10
    ai_worker_retry_max_seconds: int = 180

    cors_origins_raw: str = Field(default="", validation_alias="CORS_ORIGINS")
    log_level: str = "INFO"

    @field_validator("api_v1_prefix")
    @classmethod
    def validate_api_prefix(cls, value: str) -> str:
        value = value.strip()
        if not value.startswith("/"):
            raise ValueError("API_V1_PREFIX must start with '/'")
        return value.rstrip("/") or "/"

    @field_validator("strata_base_url")
    @classmethod
    def validate_strata_base_url(cls, value: str) -> str:
        value = value.strip().rstrip("/")
        if not value.startswith(("http://", "https://")):
            raise ValueError("STRATA_BASE_URL must be an HTTP(S) URL")
        return value

    @model_validator(mode="after")
    def validate_security_settings(self) -> "Settings":
        secret = self.jwt_secret_key.get_secret_value()
        if len(secret) < 32:
            raise ValueError("JWT_SECRET_KEY must contain at least 32 characters")
        if self.app_env.lower() == "production" and secret.startswith("dev-only-"):
            raise ValueError("Set a unique JWT_SECRET_KEY before production deployment")
        if self.access_token_expire_minutes < 1:
            raise ValueError("ACCESS_TOKEN_EXPIRE_MINUTES must be positive")
        if self.refresh_token_expire_days < 1:
            raise ValueError("REFRESH_TOKEN_EXPIRE_DAYS must be positive")
        if self.ai_worker_poll_interval_seconds <= 0:
            raise ValueError("AI_WORKER_POLL_INTERVAL_SECONDS must be positive")
        if self.ai_worker_lease_seconds < 30:
            raise ValueError("AI_WORKER_LEASE_SECONDS must be at least 30")
        if not 5 <= self.ai_worker_heartbeat_seconds < self.ai_worker_lease_seconds:
            raise ValueError("AI_WORKER_HEARTBEAT_SECONDS must be below the lease duration")
        if self.ai_worker_retry_base_seconds < 1:
            raise ValueError("AI_WORKER_RETRY_BASE_SECONDS must be positive")
        if self.ai_worker_retry_max_seconds < self.ai_worker_retry_base_seconds:
            raise ValueError("AI_WORKER_RETRY_MAX_SECONDS must be >= retry base")
        return self

    @property
    def cors_origins(self) -> list[str]:
        return [origin.strip() for origin in self.cors_origins_raw.split(",") if origin.strip()]


@lru_cache
def get_settings() -> Settings:
    return Settings()


settings = get_settings()
