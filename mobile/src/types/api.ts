export interface User {
  id: string;
  username: string;
  display_name: string;
  timezone: string;
  is_active: boolean;
}

export interface TokenResponse {
  access_token: string;
  refresh_token: string;
  token_type: string;
  user: User;
}

export type ProjectStatus = "active" | "paused" | "completed" | "archived";

export interface Project {
  id: string;
  title: string;
  description: string | null;
  start_date: string | null;
  target_date: string | null;
  status: ProjectStatus;
  created_at: string;
  updated_at: string;
}

export type TaskStatus = "todo" | "in_progress" | "done" | "cancelled";

export interface Task {
  id: string;
  project_id: string;
  parent_task_id: string | null;
  title: string;
  description: string | null;
  estimate_minutes: number | null;
  start_date: string | null;
  due_date: string | null;
  scheduled_time: string | null;
  priority: number;
  position: number;
  status: TaskStatus;
  completed_at: string | null;
  created_at: string;
  updated_at: string;
}

export interface PlannedTask {
  task_id: string;
  project_id: string;
  task_title: string;
  project_title: string;
  planned_minutes: number;
  status: "planned" | "in_progress" | "done" | "skipped";
  position: number;
  due_date: string | null;
  continuation: boolean;
}

export interface PlanningDay {
  date: string;
  capacity_minutes: number;
  buffer_minutes: number;
  reserved_minutes: number;
  planned_minutes: number;
  free_minutes: number;
  items: PlannedTask[];
}

export interface PlanningPeriod {
  start_date: string;
  end_date: string;
  scheduled_minutes: number;
  days: PlanningDay[];
  unscheduled_tasks: Array<{
    task_id: string;
    title: string;
    project_title: string;
    remaining_minutes: number;
    reason: string;
    blocked_by: string[];
    estimate_was_assumed: boolean;
  }>;
  buffer_percent?: number;
}

export interface CalendarItem {
  id: string;
  kind: "project_task" | "personal_task";
  task_id: string | null;
  title: string;
  subtitle: string;
  planned_minutes: number;
  status: string;
  due_date: string | null;
  scheduled_time: string | null;
}

export interface CalendarDay {
  date: string;
  capacity_minutes: number;
  buffer_minutes: number;
  planned_minutes: number;
  free_minutes: number;
  overload_minutes: number;
  items: CalendarItem[];
}

export interface CalendarPeriod {
  start_date: string;
  end_date: string;
  days: CalendarDay[];
}

export interface CalendarTask {
  id: string;
  title: string;
  description: string | null;
  scheduled_date: string;
  estimate_minutes: number | null;
  scheduled_time: string | null;
  status: "todo" | "done" | "skipped";
  created_at: string;
  updated_at: string;
}

export interface DecompositionTask {
  task_key: string;
  title: string;
  description: string;
  estimate_minutes: number;
  priority: number;
  depends_on: string[];
  children: DecompositionTask[];
}

export interface DecompositionDraft {
  summary: string;
  assumptions: string[];
  tasks: DecompositionTask[];
}

export interface AIJob {
  id: string;
  project_id: string | null;
  job_type: string;
  status: "queued" | "running" | "succeeded" | "failed" | "cancelled";
  result_json: DecompositionDraft | null;
  error_code: string | null;
  error_message: string | null;
  attempt_count: number;
  max_attempts: number;
  created_at: string;
  started_at: string | null;
  finished_at: string | null;
  applied_at: string | null;
}
