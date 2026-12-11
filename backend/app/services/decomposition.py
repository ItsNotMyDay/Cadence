import json
from typing import Any

import httpx
from pydantic import ValidationError

from app.integrations.llm import StrataClient
from app.schemas.decomposition import DecompositionDraft


class TransientAIError(Exception):
    """An LLM call or model output failed in a way that may succeed on retry."""


class PermanentAIError(Exception):
    """The job request is invalid or cannot be processed by this worker."""


SYSTEM_PROMPT = """You are the planning assistant inside Cadence.
Your goal is to turn a large project into clear, small, achievable tasks without
overloading the user. Be practical, calm, specific and avoid motivational filler.

You MUST return only JSON matching the supplied JSON Schema.
Do not include Markdown fences, commentary, or additional keys.
Represent phases as parent tasks and actionable work as child tasks.
A task should normally take 15-90 minutes. Split work that is likely to take longer.
Use dependencies only when one task genuinely cannot start before another.
Do not invent fixed calendar dates. Calendar placement is handled separately by Cadence.
Do not create a task for every tiny click. Prefer concrete outcomes that can be checked.
Use realistic estimates and keep the total plan understandable.
"""


def build_messages(input_data: dict[str, Any]) -> list[dict[str, str]]:
    project = input_data.get("project")
    preferences = input_data.get("preferences", {})
    if not isinstance(project, dict) or not isinstance(project.get("title"), str):
        raise PermanentAIError("The project snapshot is incomplete")

    context = {
        "project": project,
        "user_preferences": preferences,
        "additional_context": input_data.get("additional_context"),
        "output_rules": {
            "max_total_tasks": 80,
            "max_nesting_levels": 4,
            "task_estimate_minutes": "5 to 480",
            "priority_scale": "1 is low, 5 is high",
            "task_keys": "unique short identifiers using letters, numbers, underscores or hyphens",
            "dependencies": "refer to task_key values anywhere in the task tree",
        },
    }
    return [
        {"role": "system", "content": SYSTEM_PROMPT},
        {
            "role": "user",
            "content": (
                "Create a structured decomposition for this project. "
                "The response must be JSON and must match the JSON Schema.\n\n"
                + json.dumps(context, ensure_ascii=False, indent=2)
            ),
        },
    ]


def extract_message_content(response: dict[str, Any]) -> str:
    try:
        content = response["choices"][0]["message"]["content"]
    except (KeyError, IndexError, TypeError) as exc:
        raise TransientAIError("Strata returned an unexpected chat-completion response") from exc

    if isinstance(content, str) and content.strip():
        return content.strip()
    raise TransientAIError("Strata returned an empty or non-text answer")


async def generate_decomposition(
    input_data: dict[str, Any],
    client: StrataClient | None = None,
) -> dict[str, Any]:
    llm = client or StrataClient()
    messages = build_messages(input_data)
    response_format = {
        "type": "json_schema",
        "json_schema": {
            "name": "cadence_decomposition",
            "strict": True,
            "schema": DecompositionDraft.model_json_schema(),
        },
    }

    try:
        response = await llm.chat_completion(
            messages,
            temperature=0.25,
            max_tokens=7000,
            response_format=response_format,
        )
    except httpx.HTTPStatusError as exc:
        if exc.response.status_code in (400, 401, 403, 404):
            raise PermanentAIError(
                f"Strata rejected the request (HTTP {exc.response.status_code})"
            ) from exc
        raise TransientAIError(
            f"Strata returned HTTP {exc.response.status_code}"
        ) from exc
    except (httpx.TimeoutException, httpx.RequestError) as exc:
        raise TransientAIError("Strata is unavailable or timed out") from exc

    content = extract_message_content(response)
    try:
        raw = json.loads(content)
    except json.JSONDecodeError as exc:
        raise TransientAIError("Strata returned invalid JSON") from exc

    try:
        draft = DecompositionDraft.model_validate(raw)
    except ValidationError as exc:
        # Do not log model output; it may contain private project information.
        raise TransientAIError("Strata output did not pass Cadence validation") from exc

    return draft.model_dump(mode="json")
