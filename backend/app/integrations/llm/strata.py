from typing import Any

import httpx

from app.core.config import Settings, settings


class StrataClient:
    """OpenAI-compatible client for a local Strata server.

    Strata's default local-only endpoint is http://127.0.0.1:8080/v1.
    This adapter is isolated so another OpenAI-compatible runtime can be
    supported without changing business services.
    """

    def __init__(self, config: Settings = settings) -> None:
        self.base_url = config.strata_base_url.rstrip("/")
        self.server_url = self.base_url[:-3] if self.base_url.endswith("/v1") else self.base_url
        self.api_key = (
            config.strata_api_key.get_secret_value()
            if config.strata_api_key is not None
            else None
        )
        self.model = config.strata_model
        self.timeout = config.strata_timeout_seconds

    @property
    def headers(self) -> dict[str, str]:
        headers = {"Content-Type": "application/json"}
        if self.api_key:
            headers["Authorization"] = f"Bearer {self.api_key}"
        return headers

    async def status(self) -> dict[str, Any]:
        try:
            async with httpx.AsyncClient(timeout=min(self.timeout, 8.0)) as client:
                health_response = await client.get(
                    f"{self.server_url}/health", headers=self.headers
                )
                health_response.raise_for_status()
                models_response = await client.get(
                    f"{self.base_url}/models", headers=self.headers
                )
                models_response.raise_for_status()
                payload = models_response.json()

            model_items = payload.get("data", []) if isinstance(payload, dict) else []
            loaded_models = [
                item["id"]
                for item in model_items
                if isinstance(item, dict) and isinstance(item.get("id"), str)
            ]
            return {
                "available": True,
                "base_url": self.base_url,
                "configured_model": self.model,
                "loaded_models": loaded_models,
                "message": "Strata is reachable",
            }
        except httpx.TimeoutException:
            message = "Strata did not respond before the connection timeout"
        except httpx.ConnectError:
            message = "Strata is not reachable; start the Strata server on this PC"
        except httpx.HTTPStatusError as exc:
            message = f"Strata returned HTTP {exc.response.status_code}"
        except (ValueError, KeyError):
            message = "Strata returned an unexpected response"
        except httpx.HTTPError:
            message = "Could not communicate with Strata"

        return {
            "available": False,
            "base_url": self.base_url,
            "configured_model": self.model,
            "loaded_models": [],
            "message": message,
        }

    async def chat_completion(
        self,
        messages: list[dict[str, Any]],
        *,
        model: str | None = None,
        temperature: float = 0.2,
        max_tokens: int = 2048,
        response_format: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        body: dict[str, Any] = {
            "model": model or self.model,
            "messages": messages,
            "temperature": temperature,
            "max_tokens": max_tokens,
            "stream": False,
        }
        if response_format is not None:
            body["response_format"] = response_format

        async with httpx.AsyncClient(timeout=self.timeout) as client:
            response = await client.post(
                f"{self.base_url}/chat/completions",
                headers=self.headers,
                json=body,
            )
            response.raise_for_status()
            return response.json()
