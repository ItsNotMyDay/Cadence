import json

import pytest
from pydantic import ValidationError

from app.schemas.decomposition import DecompositionDraft
from app.services.decomposition import generate_decomposition


VALID_DRAFT = {
    "summary": "Build the first usable version in small steps.",
    "assumptions": ["The user works on the project several days per week."],
    "tasks": [
        {
            "task_key": "foundation",
            "title": "Prepare the project foundation",
            "description": "Set up the initial project structure and tooling.",
            "estimate_minutes": 60,
            "priority": 4,
            "depends_on": [],
            "children": [
                {
                    "task_key": "repo",
                    "title": "Create the repository structure",
                    "description": "Add the initial folders and documentation.",
                    "estimate_minutes": 30,
                    "priority": 4,
                    "depends_on": [],
                    "children": [],
                },
                {
                    "task_key": "setup",
                    "title": "Configure the development environment",
                    "description": "Install and verify the required development tools.",
                    "estimate_minutes": 45,
                    "priority": 3,
                    "depends_on": ["repo"],
                    "children": [],
                },
            ],
        }
    ],
}


def test_decomposition_accepts_nested_tasks_and_dependencies():
    result = DecompositionDraft.model_validate(VALID_DRAFT)
    assert result.tasks[0].children[1].depends_on == ["repo"]


def test_decomposition_rejects_dependency_cycles():
    invalid = {
        "summary": "A cyclic plan",
        "tasks": [
            {
                "task_key": "first",
                "title": "First task",
                "description": "The first task depends on the second.",
                "estimate_minutes": 20,
                "depends_on": ["second"],
                "children": [],
            },
            {
                "task_key": "second",
                "title": "Second task",
                "description": "The second task depends on the first.",
                "estimate_minutes": 20,
                "depends_on": ["first"],
                "children": [],
            },
        ],
    }
    with pytest.raises(ValidationError, match="cycle"):
        DecompositionDraft.model_validate(invalid)


def test_decomposition_rejects_unknown_dependency():
    invalid = {
        "summary": "Unknown dependency",
        "tasks": [
            {
                "task_key": "first",
                "title": "First task",
                "description": "This task references a missing dependency.",
                "estimate_minutes": 20,
                "depends_on": ["missing"],
                "children": [],
            }
        ],
    }
    with pytest.raises(ValidationError, match="unknown dependency"):
        DecompositionDraft.model_validate(invalid)


@pytest.mark.asyncio
async def test_strata_response_is_schema_requested_and_pydantic_validated():
    class FakeStrata:
        async def chat_completion(self, messages, **kwargs):
            assert "JSON" in messages[1]["content"]
            response_format = kwargs["response_format"]
            assert response_format["type"] == "json_schema"
            assert response_format["json_schema"]["schema"]["type"] == "object"
            return {
                "choices": [
                    {
                        "message": {
                            "content": json.dumps(VALID_DRAFT),
                        }
                    }
                ]
            }

    result = await generate_decomposition(
        {
            "project": {"title": "Example project", "description": "Build a small app."},
            "preferences": {"daily_capacity_minutes": 90},
        },
        client=FakeStrata(),
    )
    assert result["summary"] == VALID_DRAFT["summary"]
    assert result["tasks"][0]["children"][1]["task_key"] == "setup"
