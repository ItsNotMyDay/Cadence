from typing import Self

from pydantic import BaseModel, ConfigDict, Field, model_validator


class DecompositionTask(BaseModel):
    model_config = ConfigDict(extra="forbid")

    task_key: str = Field(pattern=r"^[a-zA-Z0-9_-]{1,40}$")
    title: str = Field(min_length=3, max_length=200)
    description: str = Field(min_length=1, max_length=2000)
    estimate_minutes: int = Field(ge=5, le=480)
    priority: int = Field(ge=1, le=5, default=3)
    depends_on: list[str] = Field(default_factory=list, max_length=20)
    children: list["DecompositionTask"] = Field(default_factory=list, max_length=12)


class DecompositionDraft(BaseModel):
    model_config = ConfigDict(extra="forbid")

    summary: str = Field(min_length=1, max_length=2000)
    assumptions: list[str] = Field(default_factory=list, max_length=12)
    tasks: list[DecompositionTask] = Field(min_length=1, max_length=16)

    @model_validator(mode="after")
    def validate_task_tree(self) -> Self:
        task_keys: set[str] = set()
        dependency_edges: dict[str, list[str]] = {}
        node_count = 0

        def walk(nodes: list[DecompositionTask], depth: int = 1) -> None:
            nonlocal node_count
            if depth > 4:
                raise ValueError("Task nesting may not exceed four levels")
            for node in nodes:
                node_count += 1
                if node_count > 80:
                    raise ValueError("A decomposition may contain at most 80 tasks")
                if node.task_key in task_keys:
                    raise ValueError(f"Duplicate task_key: {node.task_key}")
                task_keys.add(node.task_key)
                dependency_edges[node.task_key] = node.depends_on
                if len(set(node.depends_on)) != len(node.depends_on):
                    raise ValueError(f"Duplicate dependency in task {node.task_key}")
                walk(node.children, depth + 1)

        walk(self.tasks)

        for task_key, dependencies in dependency_edges.items():
            for dependency in dependencies:
                if dependency not in task_keys:
                    raise ValueError(
                        f"Task {task_key} references unknown dependency {dependency}"
                    )
                if dependency == task_key:
                    raise ValueError(f"Task {task_key} cannot depend on itself")

        # Reject cycles before a user can apply the generated task graph.
        visiting: set[str] = set()
        visited: set[str] = set()

        def visit(task_key: str) -> None:
            if task_key in visiting:
                raise ValueError("Task dependencies contain a cycle")
            if task_key in visited:
                return
            visiting.add(task_key)
            for dependency in dependency_edges[task_key]:
                visit(dependency)
            visiting.remove(task_key)
            visited.add(task_key)

        for task_key in dependency_edges:
            visit(task_key)

        return self


DecompositionTask.model_rebuild()
