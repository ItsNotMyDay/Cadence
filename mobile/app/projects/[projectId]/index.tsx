import { useEffect, useMemo, useState, type ReactElement } from "react";
import {
  ActivityIndicator,
  Modal,
  Pressable,
  StyleSheet,
  Text,
  View,
} from "react-native";
import { router, useLocalSearchParams } from "expo-router";

import { Button, Card, Divider, EmptyState, LoadingState, Page, PageTitle, TextField } from "@/components/ui";
import { apiRequest } from "@/services/api/client";
import { colors } from "@/theme/colors";
import { spacing } from "@/theme/spacing";
import type {
  AIJob,
  DecompositionTask,
  Project,
  Task,
  TaskStatus,
} from "@/types/api";

function validateDateRange(start: string, end: string, label: string): string | null {
  const pattern = /^\d{4}-\d{2}-\d{2}$/;
  if (start && !pattern.test(start)) return label + ": дата начала должна быть в формате ГГГГ-ММ-ДД.";
  if (end && !pattern.test(end)) return label + ": дата окончания должна быть в формате ГГГГ-ММ-ДД.";
  if (start && end && end < start) return label + ": дата окончания не может быть раньше даты начала.";
  return null;
}

function formatEstimate(minutes: number | null): string {
  if (!minutes) return "Время не указано";
  if (minutes < 60) return minutes + " мин";
  const hours = Math.floor(minutes / 60);
  const rest = minutes % 60;
  return rest ? hours + " ч " + rest + " мин" : hours + " ч";
}

function DraftTaskRow({
  task,
  depth,
}: {
  task: DecompositionTask;
  depth: number;
}): ReactElement {
  return (
    <View style={[styles.draftNode, { marginLeft: Math.min(depth, 3) * 12 }]}>
      <View style={styles.draftBullet} />
      <View style={styles.draftBody}>
        <Text style={styles.draftTitle}>{task.title}</Text>
        <Text style={styles.draftMeta}>{formatEstimate(task.estimate_minutes)} · приоритет {task.priority}/5</Text>
        {task.description ? <Text style={styles.draftDescription}>{task.description}</Text> : null}
        {task.children.map((child) => (
          <DraftTaskRow key={child.task_key} task={child} depth={depth + 1} />
        ))}
      </View>
    </View>
  );
}

function TaskRow({
  task,
  depth,
  onToggle,
  onEditDates,
}: {
  task: Task;
  depth: number;
  onToggle: () => void;
  onEditDates: () => void;
}) {
  const done = task.status === "done";
  return (
    <View style={[styles.taskRow, { marginLeft: Math.min(depth, 3) * 13 }]}>
      <Pressable
        accessibilityRole="checkbox"
        accessibilityState={{ checked: done }}
        onPress={onToggle}
        style={[styles.checkbox, done ? styles.checkboxDone : null]}
      >
        {done ? <Text style={styles.checkmark}>✓</Text> : null}
      </Pressable>
      <View style={styles.taskCopy}>
        <Text style={[styles.taskTitle, done ? styles.taskDone : null]}>{task.title}</Text>
        <Text style={styles.taskMeta}>
          {formatEstimate(task.estimate_minutes)}
          {task.priority >= 4 ? " · важная" : ""}
          {task.start_date ? " · с " + task.start_date : ""}
          {task.due_date ? " · до " + task.due_date : ""}
        </Text>
      </View>
      <Pressable onPress={onEditDates} style={styles.taskDateButton}>
        <Text style={styles.taskDateButtonText}>Даты</Text>
      </Pressable>
      <Text style={[styles.taskState, done ? styles.taskStateDone : null]}>
        {done ? "Готово" : task.status === "in_progress" ? "В работе" : "К выполнению"}
      </Text>
    </View>
  );
}

export default function ProjectDetailScreen() {
  const params = useLocalSearchParams<{ projectId: string }>();
  const projectId = Array.isArray(params.projectId) ? params.projectId[0] : params.projectId;

  const [project, setProject] = useState<Project | null>(null);
  const [tasks, setTasks] = useState<Task[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [taskTitle, setTaskTitle] = useState("");
  const [taskEstimate, setTaskEstimate] = useState("");
  const [taskStartDate, setTaskStartDate] = useState("");
  const [taskDueDate, setTaskDueDate] = useState("");
  const [projectStartDate, setProjectStartDate] = useState("");
  const [projectEndDate, setProjectEndDate] = useState("");
  const [savingProjectDates, setSavingProjectDates] = useState(false);
  const [editingTask, setEditingTask] = useState<Task | null>(null);
  const [editingTaskStartDate, setEditingTaskStartDate] = useState("");
  const [editingTaskDueDate, setEditingTaskDueDate] = useState("");
  const [savingTaskDates, setSavingTaskDates] = useState(false);
  const [creatingTask, setCreatingTask] = useState(false);
  const [aiContext, setAiContext] = useState("");
  const [aiJob, setAiJob] = useState<AIJob | null>(null);
  const [aiBusy, setAiBusy] = useState(false);
  const [aiError, setAiError] = useState("");
  const [applied, setApplied] = useState(false);

  async function loadProject() {
    if (!projectId) return;
    try {
      setError("");
      const [projectData, taskData] = await Promise.all([
        apiRequest<Project>("/projects/" + projectId),
        apiRequest<Task[]>("/projects/" + projectId + "/tasks"),
      ]);
      setProject(projectData);
      setProjectStartDate(projectData.start_date ?? "");
      setProjectEndDate(projectData.target_date ?? "");
      setTasks(taskData);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "Не удалось загрузить проект.");
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    loadProject().catch(() => undefined);
  }, [projectId]);

  useEffect(() => {
    if (!aiJob || (aiJob.status !== "queued" && aiJob.status !== "running")) {
      return;
    }

    let attempts = 0;
    const interval = setInterval(() => {
      attempts += 1;
      if (attempts > 120) {
        clearInterval(interval);
        setAiError("Генерация всё ещё выполняется. Можно вернуться к проекту позже.");
        return;
      }

      apiRequest<AIJob>("/ai/jobs/" + aiJob.id)
        .then(setAiJob)
        .catch((reason) => {
          setAiError(reason instanceof Error ? reason.message : "Не удалось проверить статус генерации.");
        });
    }, 2000);

    return () => clearInterval(interval);
  }, [aiJob?.id, aiJob?.status]);

  const taskDepth = useMemo(() => {
    const byId = new Map(tasks.map((task) => [task.id, task] as const));
    const depths = new Map<string, number>();
    for (const task of tasks) {
      let depth = 0;
      let parentId = task.parent_task_id;
      const seen = new Set<string>();
      while (parentId && byId.has(parentId) && !seen.has(parentId)) {
        seen.add(parentId);
        depth += 1;
        parentId = byId.get(parentId)?.parent_task_id ?? null;
      }
      depths.set(task.id, depth);
    }
    return depths;
  }, [tasks]);

  async function saveProjectDates() {
    if (!projectId) return;
    const issue = validateDateRange(projectStartDate.trim(), projectEndDate.trim(), "Проект");
    if (issue) {
      setError(issue);
      return;
    }
    setSavingProjectDates(true);
    setError("");
    try {
      const updated = await apiRequest<Project>("/projects/" + projectId, {
        method: "PATCH",
        body: JSON.stringify({
          start_date: projectStartDate.trim() || null,
          target_date: projectEndDate.trim() || null,
        }),
      });
      setProject(updated);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "Не удалось сохранить даты проекта.");
    } finally {
      setSavingProjectDates(false);
    }
  }

  function openTaskDates(task: Task) {
    setEditingTask(task);
    setEditingTaskStartDate(task.start_date ?? "");
    setEditingTaskDueDate(task.due_date ?? "");
  }

  async function saveTaskDates() {
    if (!editingTask) return;
    const issue = validateDateRange(editingTaskStartDate.trim(), editingTaskDueDate.trim(), "Задача");
    if (issue) {
      setError(issue);
      return;
    }
    setSavingTaskDates(true);
    setError("");
    try {
      const updated = await apiRequest<Task>("/tasks/" + editingTask.id, {
        method: "PATCH",
        body: JSON.stringify({
          start_date: editingTaskStartDate.trim() || null,
          due_date: editingTaskDueDate.trim() || null,
        }),
      });
      setTasks((current) => current.map((task) => task.id === updated.id ? updated : task));
      setEditingTask(null);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "Не удалось сохранить даты задачи.");
    } finally {
      setSavingTaskDates(false);
    }
  }

  async function addTask() {
    if (!projectId || !taskTitle.trim()) return;
    const dateIssue = validateDateRange(taskStartDate.trim(), taskDueDate.trim(), "Задача");
    if (dateIssue) {
      setError(dateIssue);
      return;
    }
    setCreatingTask(true);
    setError("");
    try {
      const estimate = taskEstimate.trim() ? Number(taskEstimate) : null;
      if (estimate !== null && (!Number.isInteger(estimate) || estimate <= 0)) {
        throw new Error("Оценка времени должна быть целым числом минут.");
      }

      const created = await apiRequest<Task>("/projects/" + projectId + "/tasks", {
        method: "POST",
        body: JSON.stringify({
          title: taskTitle.trim(),
          estimate_minutes: estimate,
          start_date: taskStartDate.trim() || null,
          due_date: taskDueDate.trim() || null,
        }),
      });
      setTasks((current) => [...current, created]);
      setTaskTitle("");
      setTaskEstimate("");
      setTaskStartDate("");
      setTaskDueDate("");
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "Не удалось добавить задачу.");
    } finally {
      setCreatingTask(false);
    }
  }

  async function toggleTask(task: Task) {
    const nextStatus: TaskStatus = task.status === "done" ? "todo" : "done";
    try {
      const updated = await apiRequest<Task>("/tasks/" + task.id, {
        method: "PATCH",
        body: JSON.stringify({ status: nextStatus }),
      });
      setTasks((current) => current.map((item) => item.id === task.id ? updated : item));
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "Не удалось обновить задачу.");
    }
  }

  async function startDecomposition() {
    if (!projectId) return;
    setAiBusy(true);
    setAiError("");
    setApplied(false);
    setAiJob(null);
    try {
      const job = await apiRequest<AIJob>(
        "/projects/" + projectId + "/ai/decomposition-jobs",
        {
          method: "POST",
          body: JSON.stringify({ additional_context: aiContext.trim() || null }),
        },
      );
      setAiJob(job);
    } catch (reason) {
      setAiError(reason instanceof Error ? reason.message : "Не удалось отправить запрос ИИ.");
    } finally {
      setAiBusy(false);
    }
  }

  async function cancelDecomposition() {
    if (!aiJob) return;
    try {
      const cancelled = await apiRequest<AIJob>("/ai/jobs/" + aiJob.id + "/cancel", {
        method: "POST",
      });
      setAiJob(cancelled);
    } catch (reason) {
      setAiError(reason instanceof Error ? reason.message : "Не удалось отменить генерацию.");
    }
  }

  async function applyDecomposition() {
    if (!aiJob) return;
    setAiBusy(true);
    setAiError("");
    try {
      await apiRequest("/ai/jobs/" + aiJob.id + "/apply", { method: "POST" });
      setApplied(true);
      await loadProject();
    } catch (reason) {
      setAiError(reason instanceof Error ? reason.message : "Не удалось добавить задачи в проект.");
    } finally {
      setAiBusy(false);
    }
  }

  if (loading) {
    return <LoadingState label="Открываем проект..." />;
  }

  if (!project) {
    return (
      <Page>
        <Button variant="ghost" onPress={() => router.back()}>← Назад к проектам</Button>
        <EmptyState
          title="Проект не найден"
          description={error || "Возможно, он был удалён или у вас нет к нему доступа."}
        />
      </Page>
    );
  }

  const doneCount = tasks.filter((task) => task.status === "done").length;

  return (
    <Page>
      <Pressable onPress={() => router.back()} style={styles.back}>
        <Text style={styles.backText}>← Все проекты</Text>
      </Pressable>

      <PageTitle eyebrow="ПРОЕКТ" title={project.title} subtitle={project.description || "Здесь будут собраны шаги к вашей цели."} />

      <Card style={styles.dateCard}>
        <Text style={styles.dateCardTitle}>Сроки проекта</Text>
        <TextField
          label="Дата начала"
          value={projectStartDate}
          onChangeText={setProjectStartDate}
          placeholder="ГГГГ-ММ-ДД"
          autoCapitalize="none"
          hint="Оставьте пустым, если проект уже можно начинать."
        />
        <TextField
          label="Дата окончания"
          value={projectEndDate}
          onChangeText={setProjectEndDate}
          placeholder="ГГГГ-ММ-ДД"
          autoCapitalize="none"
        />
        <Button onPress={saveProjectDates} loading={savingProjectDates} variant="secondary">
          Сохранить даты проекта
        </Button>
      </Card>

      <Card style={styles.progressCard}>
        <View style={styles.progressHeader}>
          <Text style={styles.progressLabel}>ПРОГРЕСС</Text>
          <Text style={styles.progressValue}>{doneCount} из {tasks.length}</Text>
        </View>
        <View style={styles.progressTrack}>
          <View
            style={[
              styles.progressFill,
              { width: (tasks.length ? (doneCount / tasks.length) * 100 : 0) + "%" },
            ]}
          />
        </View>
        <Text style={styles.progressHint}>
          {project.target_date ? "Цель: " + project.target_date : "Без установленного срока"}
        </Text>
      </Card>

      <View style={styles.sectionHeader}>
        <Text style={styles.sectionTitle}>Задачи</Text>
        <Text style={styles.sectionCount}>{tasks.length}</Text>
      </View>

      <Card style={styles.taskList}>
        {tasks.length === 0 ? (
          <EmptyState
            title="Пока нет задач"
            description="Добавьте первую задачу или попросите Cadence разбить цель на шаги."
          />
        ) : (
          tasks
            .slice()
            .sort((a, b) => a.position - b.position || a.created_at.localeCompare(b.created_at))
            .map((task, index) => (
              <View key={task.id}>
                {index > 0 ? <Divider /> : null}
                <TaskRow
                  task={task}
                  depth={taskDepth.get(task.id) ?? 0}
                  onToggle={() => toggleTask(task)}
                  onEditDates={() => openTaskDates(task)}
                />
              </View>
            ))
        )}
        <Divider />
        <View style={styles.addTask}>
          <TextField
            label="Быстро добавить задачу"
            value={taskTitle}
            onChangeText={setTaskTitle}
            placeholder="Что нужно сделать?"
            returnKeyType="done"
            onSubmitEditing={addTask}
          />
          <View style={styles.dateInputRow}>
            <View style={styles.dateInput}>
              <TextField
                label="Начать с"
                value={taskStartDate}
                onChangeText={setTaskStartDate}
                placeholder="ГГГГ-ММ-ДД"
                autoCapitalize="none"
              />
            </View>
            <View style={styles.dateInput}>
              <TextField
                label="Закончить до"
                value={taskDueDate}
                onChangeText={setTaskDueDate}
                placeholder="ГГГГ-ММ-ДД"
                autoCapitalize="none"
              />
            </View>
          </View>
          <View style={styles.estimateRow}>
            <View style={styles.estimateInput}>
              <TextField
                label="Оценка, минут"
                value={taskEstimate}
                onChangeText={setTaskEstimate}
                placeholder="Например, 30"
                keyboardType="number-pad"
              />
            </View>
            <Button onPress={addTask} loading={creatingTask} disabled={!taskTitle.trim()}>
              Добавить
            </Button>
          </View>
        </View>
      </Card>

      <Modal
        visible={Boolean(editingTask)}
        transparent
        animationType="slide"
        onRequestClose={() => setEditingTask(null)}
      >
        <View style={styles.modalBackdrop}>
          <View style={styles.modalCard}>
            <Text style={styles.modalTitle}>Сроки задачи</Text>
            <Text style={styles.modalSubtitle}>{editingTask?.title}</Text>
            <TextField
              label="Дата начала"
              value={editingTaskStartDate}
              onChangeText={setEditingTaskStartDate}
              placeholder="ГГГГ-ММ-ДД"
              autoCapitalize="none"
            />
            <TextField
              label="Дата окончания"
              value={editingTaskDueDate}
              onChangeText={setEditingTaskDueDate}
              placeholder="ГГГГ-ММ-ДД"
              autoCapitalize="none"
            />
            <Button onPress={saveTaskDates} loading={savingTaskDates}>Сохранить</Button>
            <Button variant="ghost" onPress={() => setEditingTask(null)}>Отмена</Button>
          </View>
        </View>
      </Modal>

      {error ? <Text style={styles.error}>{error}</Text> : null}

      <Card style={styles.aiCard}>
        <View style={styles.aiHeading}>
          <View style={styles.aiIcon}><Text style={styles.aiIconText}>✳</Text></View>
          <View style={styles.aiTitleWrap}>
            <Text style={styles.aiTitle}>Попросить ИИ разбить цель</Text>
            <Text style={styles.aiSubtitle}>Получите черновик структуры задач. Ничего не добавится без вашего подтверждения.</Text>
          </View>
        </View>
        <TextField
          label="Что важно учесть? (необязательно)"
          value={aiContext}
          onChangeText={setAiContext}
          placeholder="Ограничения, пожелания, важные этапы..."
          multiline
        />
        <Button
          onPress={startDecomposition}
          loading={aiBusy && !aiJob}
          disabled={Boolean(aiJob && (aiJob.status === "queued" || aiJob.status === "running"))}
        >
          Разложить на задачи
        </Button>

        {aiError ? <Text style={styles.error}>{aiError}</Text> : null}
        {aiJob && (aiJob.status === "queued" || aiJob.status === "running") ? (
          <View style={styles.jobStatus}>
            <ActivityIndicator color={colors.primary} />
            <View style={styles.jobStatusCopy}>
              <Text style={styles.jobTitle}>
                {aiJob.status === "queued" ? "Запрос в очереди" : "ИИ подбирает шаги"}
              </Text>
              <Text style={styles.aiSubtitle}>
                Убедитесь, что на компьютере запущен Cadence AI Worker и доступен Strata.
              </Text>
            </View>
            <Pressable onPress={cancelDecomposition}>
              <Text style={styles.cancelText}>Отмена</Text>
            </Pressable>
          </View>
        ) : null}

        {aiJob?.status === "failed" ? (
          <Text style={styles.error}>{aiJob.error_message || "Не удалось выполнить декомпозицию."}</Text>
        ) : null}
        {aiJob?.status === "cancelled" ? (
          <Text style={styles.aiSubtitle}>Генерация отменена.</Text>
        ) : null}

        {aiJob?.status === "succeeded" && aiJob.result_json ? (
          <View style={styles.draft}>
            <Text style={styles.draftHeading}>Черновик от ИИ</Text>
            <Text style={styles.draftSummary}>{aiJob.result_json.summary}</Text>
            {aiJob.result_json.assumptions.length > 0 ? (
              <View style={styles.assumptions}>
                <Text style={styles.assumptionsTitle}>Предположения</Text>
                {aiJob.result_json.assumptions.map((item, index) => (
                  <Text key={index} style={styles.assumption}>• {item}</Text>
                ))}
              </View>
            ) : null}
            {aiJob.result_json.tasks.map((task) => (
              <DraftTaskRow key={task.task_key} task={task} depth={0} />
            ))}
            {applied ? (
              <Text style={styles.successText}>Задачи добавлены в проект.</Text>
            ) : (
              <Button onPress={applyDecomposition} loading={aiBusy}>
                Подтвердить и добавить задачи
              </Button>
            )}
          </View>
        ) : null}
      </Card>
    </Page>
  );
}

const styles = StyleSheet.create({
  back: { alignSelf: "flex-start", paddingVertical: 2 },
  backText: { color: colors.primary, fontSize: 13, fontWeight: "700" },
  progressCard: { gap: 12 },
  dateCard: { gap: 12 },
  dateCardTitle: { color: colors.ink, fontSize: 15, fontWeight: "700" },
  dateInputRow: { flexDirection: "row", gap: spacing.sm },
  dateInput: { flex: 1 },
  taskDateButton: { paddingHorizontal: 5, paddingVertical: 6 },
  taskDateButtonText: { color: colors.primary, fontSize: 10, fontWeight: "700" },
  modalBackdrop: { flex: 1, justifyContent: "flex-end", backgroundColor: "rgba(22, 32, 27, 0.35)" },
  modalCard: {
    backgroundColor: colors.background, borderTopLeftRadius: 26, borderTopRightRadius: 26,
    padding: 22, paddingBottom: 34, gap: spacing.md,
  },
  modalTitle: { color: colors.ink, fontSize: 21, fontWeight: "700" },
  modalSubtitle: { color: colors.muted, fontSize: 13, lineHeight: 18 },
  progressHeader: { flexDirection: "row", justifyContent: "space-between", alignItems: "center" },
  progressLabel: { color: colors.muted, fontSize: 10, fontWeight: "700", letterSpacing: 1.1 },
  progressValue: { color: colors.primary, fontSize: 13, fontWeight: "700" },
  progressTrack: { height: 7, borderRadius: 4, backgroundColor: colors.surfaceMuted, overflow: "hidden" },
  progressFill: { height: 7, borderRadius: 4, backgroundColor: colors.primary },
  progressHint: { color: colors.muted, fontSize: 11 },
  sectionHeader: { flexDirection: "row", alignItems: "center", gap: 9, marginBottom: -5 },
  sectionTitle: { color: colors.ink, fontSize: 19, fontWeight: "700" },
  sectionCount: {
    color: colors.primary, backgroundColor: colors.primarySoft, overflow: "hidden",
    borderRadius: 9, paddingHorizontal: 8, paddingVertical: 3, fontSize: 11, fontWeight: "700",
  },
  taskList: { gap: 13 },
  taskRow: { flexDirection: "row", alignItems: "center", gap: 11, paddingVertical: 4 },
  checkbox: {
    width: 23, height: 23, borderRadius: 8, borderWidth: 1.5, borderColor: "#C9CEC8",
    alignItems: "center", justifyContent: "center",
  },
  checkboxDone: { backgroundColor: colors.primary, borderColor: colors.primary },
  checkmark: { color: colors.white, fontSize: 14, fontWeight: "700" },
  taskCopy: { flex: 1, gap: 3 },
  taskTitle: { color: colors.ink, fontSize: 14, fontWeight: "600" },
  taskDone: { color: colors.muted, textDecorationLine: "line-through" },
  taskMeta: { color: colors.muted, fontSize: 11 },
  taskState: { color: colors.muted, fontSize: 10 },
  taskStateDone: { color: colors.success },
  addTask: { gap: spacing.sm },
  estimateRow: { flexDirection: "row", alignItems: "flex-end", gap: spacing.sm },
  estimateInput: { flex: 1 },
  error: { color: colors.danger, fontSize: 13, lineHeight: 19 },
  aiCard: { backgroundColor: "#FBFAF6", borderColor: "#E9E2D6" },
  aiHeading: { flexDirection: "row", gap: 12, alignItems: "flex-start" },
  aiIcon: {
    width: 38, height: 38, borderRadius: 14, backgroundColor: colors.accentSoft,
    alignItems: "center", justifyContent: "center",
  },
  aiIconText: { color: "#A66F39", fontSize: 20 },
  aiTitleWrap: { flex: 1, gap: 4 },
  aiTitle: { color: colors.ink, fontSize: 16, fontWeight: "700" },
  aiSubtitle: { color: colors.muted, fontSize: 12, lineHeight: 18 },
  jobStatus: { flexDirection: "row", gap: 10, alignItems: "center", paddingVertical: 8 },
  jobStatusCopy: { flex: 1, gap: 3 },
  jobTitle: { color: colors.ink, fontSize: 13, fontWeight: "700" },
  cancelText: { color: colors.danger, fontSize: 12, fontWeight: "700" },
  draft: { borderTopWidth: 1, borderTopColor: colors.line, paddingTop: 16, gap: 12 },
  draftHeading: { color: colors.primary, fontSize: 11, fontWeight: "700", letterSpacing: 1 },
  draftSummary: { color: colors.ink, fontSize: 13, lineHeight: 20 },
  assumptions: { backgroundColor: colors.accentSoft, borderRadius: 12, padding: 12, gap: 6 },
  assumptionsTitle: { color: colors.ink, fontSize: 12, fontWeight: "700" },
  assumption: { color: colors.muted, fontSize: 12, lineHeight: 18 },
  draftNode: { flexDirection: "row", gap: 9, alignItems: "flex-start", paddingTop: 3 },
  draftBullet: {
    width: 7, height: 7, borderRadius: 3.5, backgroundColor: colors.accent, marginTop: 6,
  },
  draftBody: { flex: 1, gap: 4 },
  draftTitle: { color: colors.ink, fontSize: 13, fontWeight: "700" },
  draftMeta: { color: colors.primary, fontSize: 10, fontWeight: "600" },
  draftDescription: { color: colors.muted, fontSize: 11, lineHeight: 17 },
  successText: { color: colors.success, fontSize: 13, fontWeight: "700" },
});
