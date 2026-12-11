from datetime import date

from app.services.scheduler import ScheduleTask, generate_schedule


def _task(
    task_id: str,
    *,
    estimate: int | None,
    priority: int = 3,
    status: str = "todo",
    due_date: date | None = None,
    start_date: date | None = None,
) -> ScheduleTask:
    return ScheduleTask(
        id=task_id,
        project_id="project",
        project_title="Project",
        title=task_id,
        estimate_minutes=estimate,
        priority=priority,
        status=status,
        due_date=due_date,
        project_target_date=None,
        start_date=start_date,
    )


def test_scheduler_respects_dependencies_priority_and_daily_buffer():
    monday = date(2026, 12, 14)
    result = generate_schedule(
        tasks=[
            _task("prepare", estimate=40, priority=3),
            _task("dependent", estimate=30, priority=5),
            _task("small", estimate=40, priority=1),
        ],
        prerequisites={"dependent": {"prepare"}},
        start_date=monday,
        days=2,
        working_days=["mon", "tue"],
        capacities_by_date={monday: 60, date(2026, 12, 15): 60},
        buffer_percent=20,
    )

    first_day = result.days[0]
    second_day = result.days[1]
    assert first_day.buffer_minutes == 12
    assert first_day.planned_minutes == 48
    assert [(item.task_id, item.planned_minutes) for item in first_day.items] == [
        ("prepare", 40),
        ("dependent", 8),
    ]
    assert [(item.task_id, item.planned_minutes) for item in second_day.items] == [
        ("dependent", 22),
        ("small", 26),
    ]
    assert all(day.planned_minutes <= day.capacity_minutes - day.buffer_minutes for day in result.days)


def test_scheduler_splits_long_tasks_and_does_not_schedule_on_non_working_days():
    monday = date(2026, 12, 14)
    result = generate_schedule(
        tasks=[_task("long", estimate=130), _task("later", estimate=20, priority=1)],
        prerequisites={},
        start_date=monday,
        days=3,
        working_days=["mon", "tue"],
        capacities_by_date={
            monday: 100,
            date(2026, 12, 15): 100,
            date(2026, 12, 16): 100,
        },
        buffer_percent=20,
    )

    assert [(item.task_id, item.planned_minutes) for item in result.days[0].items] == [
        ("long", 80)
    ]
    assert [(item.task_id, item.planned_minutes) for item in result.days[1].items] == [
        ("long", 50),
        ("later", 20),
    ]
    assert result.days[2].items == []


def test_scheduler_reports_missing_estimates_and_dependency_blockers():
    monday = date(2026, 12, 14)
    result = generate_schedule(
        tasks=[
            _task("unknown", estimate=30, priority=4),
            _task("blocked", estimate=45),
            _task("missing-estimate", estimate=None, priority=1),
        ],
        prerequisites={"blocked": {"not-finished"}},
        start_date=monday,
        days=1,
        working_days=["mon"],
        capacities_by_date={monday: 40},
        buffer_percent=25,
    )

    assert result.days[0].planned_minutes == 30
    blocked = {item.task_id: item for item in result.unscheduled_tasks}
    assert blocked["blocked"].reason == "dependency_blocked"
    assert blocked["blocked"].blocked_by == ("not-finished",)
    assert blocked["missing-estimate"].estimate_was_assumed is True



def test_scheduler_respects_task_start_date_and_personal_calendar_reservations():
    monday = date(2026, 12, 14)
    tuesday = date(2026, 12, 15)
    result = generate_schedule(
        tasks=[
            _task("starts-tuesday", estimate=40, start_date=tuesday),
            _task("available-monday", estimate=40),
        ],
        prerequisites={},
        start_date=monday,
        days=2,
        working_days=["mon", "tue"],
        capacities_by_date={monday: 100, tuesday: 100},
        reserved_minutes_by_date={monday: 30},
        buffer_percent=20,
    )

    assert result.days[0].reserved_minutes == 30
    assert result.days[0].planned_minutes == 40
    assert result.days[0].free_minutes == 10
    assert [item.task_id for item in result.days[1].items] == ["starts-tuesday"]


def test_scheduler_reports_task_that_has_not_reached_its_start_date():
    monday = date(2026, 12, 14)
    result = generate_schedule(
        tasks=[_task("future", estimate=30, start_date=date(2026, 12, 15))],
        prerequisites={},
        start_date=monday,
        days=1,
        working_days=["mon"],
        capacities_by_date={monday: 100},
        buffer_percent=20,
    )

    assert result.days[0].items == []
    assert result.unscheduled_tasks[0].reason == "not_started"
