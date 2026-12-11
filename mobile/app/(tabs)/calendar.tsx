import { useEffect, useMemo, useState } from "react";
import {
  Modal,
  Pressable,
  RefreshControl,
  ScrollView,
  StyleSheet,
  Text,
  View,
} from "react-native";

import { Button, Card, EmptyState, LoadingState, Page, PageTitle, TextField } from "@/components/ui";
import { MonthCalendarModal } from "@/components/DatePickerField";
import { apiRequest } from "@/services/api/client";
import { colors } from "@/theme/colors";
import { spacing } from "@/theme/spacing";
import type { CalendarDay, CalendarItem, CalendarPeriod } from "@/types/api";

const WEEKDAYS = ["ПН", "ВТ", "СР", "ЧТ", "ПТ", "СБ", "ВС"];

function dateKey(value: Date): string {
  const year = value.getFullYear();
  const month = String(value.getMonth() + 1).padStart(2, "0");
  const day = String(value.getDate()).padStart(2, "0");
  return year + "-" + month + "-" + day;
}

function parseDate(value: string): Date {
  const [year, month, day] = value.split("-").map(Number);
  return new Date(year, month - 1, day);
}

function addDays(value: Date, count: number): Date {
  const next = new Date(value.getFullYear(), value.getMonth(), value.getDate());
  next.setDate(next.getDate() + count);
  return next;
}

function mondayOf(value: Date): Date {
  const date = new Date(value.getFullYear(), value.getMonth(), value.getDate());
  const offset = (date.getDay() + 6) % 7;
  date.setDate(date.getDate() - offset);
  return date;
}

function formatDay(value: string): string {
  return new Intl.DateTimeFormat("ru-RU", {
    weekday: "long",
    day: "numeric",
    month: "long",
  }).format(parseDate(value));
}

function formatWeek(value: Date): string {
  return new Intl.DateTimeFormat("ru-RU", {
    month: "long",
    year: "numeric",
  }).format(value);
}

function formatMinutes(minutes: number): string {
  if (minutes < 60) return minutes + " мин";
  const hours = Math.floor(minutes / 60);
  const rest = minutes % 60;
  return rest ? hours + " ч " + rest + " мин" : hours + " ч";
}

function workloadPercent(day: CalendarDay): number {
  const usable = Math.max(0, day.capacity_minutes - day.buffer_minutes);
  if (usable === 0) return day.planned_minutes > 0 ? 100 : 0;
  return Math.min(100, Math.round((day.planned_minutes / usable) * 100));
}

export default function CalendarScreen() {
  const today = useMemo(() => new Date(), []);
  const [weekStart, setWeekStart] = useState(() => mondayOf(today));
  const [selectedDate, setSelectedDate] = useState(() => dateKey(today));
  const [period, setPeriod] = useState<CalendarPeriod | null>(null);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [generating, setGenerating] = useState(false);
  const [error, setError] = useState("");
  const [modalVisible, setModalVisible] = useState(false);
  const [monthPickerVisible, setMonthPickerVisible] = useState(false);
  const [title, setTitle] = useState("");
  const [description, setDescription] = useState("");
  const [estimate, setEstimate] = useState("");
  const [scheduledTime, setScheduledTime] = useState("");
  const [savingTask, setSavingTask] = useState(false);

  const weekDays = useMemo(
    () => Array.from({ length: 7 }, (_, index) => addDays(weekStart, index)),
    [weekStart],
  );
  const weekStartKey = dateKey(weekStart);
  const selectedDay = period?.days.find((day) => day.date === selectedDate) ?? null;
  const hasProjectTasks = Boolean(period?.days.some((day) =>
    day.items.some((item) => item.kind === "project_task"),
  ));

  async function loadCalendar() {
    try {
      setError("");
      const result = await apiRequest<CalendarPeriod>(
        "/calendar?start_date=" + weekStartKey + "&days=7",
      );
      setPeriod(result);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "Не удалось загрузить календарь.");
    } finally {
      setLoading(false);
      setRefreshing(false);
    }
  }

  useEffect(() => {
    loadCalendar().catch(() => undefined);
  }, [weekStartKey]);

  function moveWeek(delta: number) {
    const next = addDays(weekStart, delta * 7);
    setWeekStart(next);
    setSelectedDate(dateKey(next));
  }

  async function generateWeekPlan() {
    setGenerating(true);
    setError("");
    try {
      await apiRequest("/planning/generate", {
        method: "POST",
        body: JSON.stringify({
          start_date: weekStartKey,
          days: 7,
          buffer_percent: 20,
        }),
      });
      await loadCalendar();
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "Не удалось распределить задачи.");
    } finally {
      setGenerating(false);
    }
  }

  async function createPersonalTask() {
    if (!title.trim()) return;
    const minutes = estimate.trim() ? Number(estimate) : null;
    if (minutes !== null && (!Number.isInteger(minutes) || minutes < 1 || minutes > 1440)) {
      setError("Длительность должна быть от 1 до 1440 минут.");
      return;
    }
    if (scheduledTime.trim() && !/^([01]\d|2[0-3]):[0-5]\d$/.test(scheduledTime.trim())) {
      setError("Время должно быть в формате ЧЧ:ММ.");
      return;
    }

    setSavingTask(true);
    setError("");
    try {
      await apiRequest("/calendar/tasks", {
        method: "POST",
        body: JSON.stringify({
          title: title.trim(),
          description: description.trim() || null,
          scheduled_date: selectedDate,
          estimate_minutes: minutes,
          scheduled_time: scheduledTime.trim() || null,
        }),
      });
      setModalVisible(false);
      setTitle("");
      setDescription("");
      setEstimate("");
      setScheduledTime("");
      await loadCalendar();
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "Не удалось добавить задачу.");
    } finally {
      setSavingTask(false);
    }
  }

  async function toggleItem(item: CalendarItem) {
    try {
      setError("");
      const nextStatus = item.status === "done" ? "todo" : "done";
      if (item.kind === "personal_task") {
        await apiRequest("/calendar/tasks/" + item.id, {
          method: "PATCH",
          body: JSON.stringify({ status: nextStatus }),
        });
      } else if (item.task_id) {
        await apiRequest("/tasks/" + item.task_id, {
          method: "PATCH",
          body: JSON.stringify({ status: nextStatus }),
        });
      }
      await loadCalendar();
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "Не удалось обновить задачу.");
    }
  }

  if (loading) {
    return <LoadingState label="Загружаем календарь..." />;
  }

  return (
    <Page scroll={false} contentStyle={styles.page}>
      <ScrollView
        contentContainerStyle={styles.content}
        showsVerticalScrollIndicator={false}
        refreshControl={
          <RefreshControl
            refreshing={refreshing}
            onRefresh={() => {
              setRefreshing(true);
              loadCalendar().catch(() => setRefreshing(false));
            }}
            tintColor={colors.primary}
          />
        }
      >
        <PageTitle
          eyebrow="ВАШЕ ВРЕМЯ"
          title="Календарь"
          subtitle="Посмотрите, насколько загружен каждый день, и распределяйте дела без спешки."
        />

        <View style={styles.weekNavigation}>
          <Pressable onPress={() => moveWeek(-1)} style={styles.weekArrow}>
            <Text style={styles.weekArrowText}>‹</Text>
          </Pressable>
          <Pressable onPress={() => setMonthPickerVisible(true)} style={styles.weekTitleWrap}>
            <Text style={styles.weekTitle}>{formatWeek(weekStart)} ▾</Text>
            <Text style={styles.weekSubtitle}>
              {weekDays[0].getDate()}–{weekDays[6].getDate()} числа · выбрать дату
            </Text>
          </Pressable>
          <Pressable onPress={() => { const now = new Date(); setSelectedDate(dateKey(now)); setWeekStart(mondayOf(now)); }} style={styles.todayButton}>
            <Text style={styles.todayButtonText}>Сегодня</Text>
          </Pressable>
          <Pressable onPress={() => moveWeek(1)} style={styles.weekArrow}>
            <Text style={styles.weekArrowText}>›</Text>
          </Pressable>
        </View>

        <View style={styles.weekStrip}>
          {weekDays.map((date, index) => {
            const key = dateKey(date);
            const day = period?.days.find((item) => item.date === key);
            const selected = key === selectedDate;
            const percent = day ? workloadPercent(day) : 0;
            const overloaded = Boolean(day && day.overload_minutes > 0);
            return (
              <Pressable
                key={key}
                onPress={() => setSelectedDate(key)}
                style={[styles.dayButton, selected ? styles.dayButtonSelected : null]}
              >
                <Text style={[styles.dayWeekday, selected ? styles.dayTextSelected : null]}>
                  {WEEKDAYS[index]}
                </Text>
                <Text style={[styles.dayNumber, selected ? styles.dayTextSelected : null]}>
                  {date.getDate()}
                </Text>
                <View style={[styles.dayLoadTrack, selected ? styles.dayLoadTrackSelected : null]}>
                  <View
                    style={[
                      styles.dayLoadFill,
                      { width: percent + "%" },
                      overloaded ? styles.dayLoadOverloaded : null,
                    ]}
                  />
                </View>
                <Text style={[styles.dayLoadText, selected ? styles.dayTextSelected : null]}>
                  {day ? (day.planned_minutes ? formatMinutes(day.planned_minutes) : "—") : " "}
                </Text>
              </Pressable>
            );
          })}
        </View>

        {error ? (
          <Card style={styles.errorCard}>
            <Text style={styles.errorText}>{error}</Text>
            <Button variant="secondary" onPress={loadCalendar}>Повторить</Button>
          </Card>
        ) : null}

        {selectedDay ? (
          <>
            <Card style={styles.loadCard}>
              <View style={styles.loadHeader}>
                <View style={styles.loadHeading}>
                  <Text style={styles.loadEyebrow}>ЗАГРУЖЕННОСТЬ</Text>
                  <Text style={styles.selectedDate}>{formatDay(selectedDay.date)}</Text>
                </View>
                <View style={styles.loadNumber}>
                  <Text style={styles.loadNumberValue}>{selectedDay.planned_minutes}</Text>
                  <Text style={styles.loadNumberLabel}>минут</Text>
                </View>
              </View>
              <View style={styles.loadTrack}>
                <View
                  style={[
                    styles.loadFill,
                    { width: workloadPercent(selectedDay) + "%" },
                    selectedDay.overload_minutes > 0 ? styles.loadFillOverloaded : null,
                  ]}
                />
              </View>
              <View style={styles.loadFooter}>
                <Text style={styles.loadMeta}>
                  Свободно {formatMinutes(selectedDay.free_minutes)}
                </Text>
                <Text style={styles.loadMeta}>
                  Лимит {formatMinutes(Math.max(0, selectedDay.capacity_minutes - selectedDay.buffer_minutes))}
                </Text>
              </View>
              {selectedDay.overload_minutes > 0 ? (
                <Text style={styles.overloadText}>
                  Перегрузка на {formatMinutes(selectedDay.overload_minutes)}. Попробуйте перенести часть дел.
                </Text>
              ) : null}
            </Card>

            <View style={styles.sectionHeader}>
              <View>
                <Text style={styles.sectionTitle}>Задачи дня</Text>
                <Text style={styles.sectionSubtitle}>
                  {selectedDay.items.length} {selectedDay.items.length === 1 ? "дело" : "дел"}
                </Text>
              </View>
              <Button onPress={() => setModalVisible(true)}>＋ Добавить</Button>
            </View>

            {selectedDay.items.length > 0 ? (
              selectedDay.items.slice().sort((a, b) => Number(a.status === "done") - Number(b.status === "done")).map((item) => {
                const done = item.status === "done";
                return (
                  <Card key={item.id} style={[styles.itemCard, done ? styles.itemCardDone : null]}>
                    <Pressable
                      accessibilityRole="checkbox"
                      accessibilityState={{ checked: done }}
                      onPress={() => toggleItem(item)}
                      style={[styles.check, done ? styles.checkDone : null]}
                    >
                      {done ? <Text style={styles.checkmark}>✓</Text> : null}
                    </Pressable>
                    <View style={styles.itemCopy}>
                      <Text style={[styles.itemTitle, done ? styles.itemTitleDone : null]}>
                        {item.title}
                      </Text>
                      <Text style={styles.itemSubtitle}>{item.subtitle}</Text>
                      {item.scheduled_time ? <Text style={styles.itemTime}>В {item.scheduled_time.slice(0, 5)}</Text> : null}
                      {item.due_date ? (
                        <Text style={styles.itemDeadline}>Дедлайн: {item.due_date}</Text>
                      ) : null}
                    </View>
                    {item.planned_minutes > 0 ? <Text style={styles.itemMinutes}>{formatMinutes(item.planned_minutes)}</Text> : null}
                  </Card>
                );
              })
            ) : (
              <Card>
                <EmptyState
                  title="Пока свободный день"
                  description="Добавьте личное дело или распределите задачи активных проектов."
                  action={
                    <Button onPress={() => setModalVisible(true)}>Добавить задачу</Button>
                  }
                />
              </Card>
            )}

            {!hasProjectTasks ? (
              <Button
                variant="secondary"
                onPress={generateWeekPlan}
                loading={generating}
              >
                Распределить задачи проектов на неделю
              </Button>
            ) : null}
          </>
        ) : (
          <Card>
            <EmptyState
              title="Не удалось выбрать день"
              description="Обновите календарь, чтобы загрузить выбранную неделю."
              action={<Button onPress={loadCalendar}>Обновить</Button>}
            />
          </Card>
        )}

        <Text style={styles.footerNote}>
          Личные задачи учитываются в загрузке дня и резервируют время при автоматическом планировании.
        </Text>
      </ScrollView>

      <Modal
        visible={modalVisible}
        transparent
        animationType="slide"
        onRequestClose={() => setModalVisible(false)}
      >
        <View style={styles.modalBackdrop}>
          <View style={styles.modalCard}>
            <Text style={styles.modalTitle}>Личная задача</Text>
            <Text style={styles.modalSubtitle}>Добавить на {formatDay(selectedDate)}</Text>
            <TextField
              label="Что нужно сделать?"
              value={title}
              onChangeText={setTitle}
              placeholder="Например, купить продукты"
              autoFocus
              maxLength={200}
            />
            <TextField
              label="Описание (необязательно)"
              value={description}
              onChangeText={setDescription}
              placeholder="Детали или заметки"
              multiline
              maxLength={10000}
            />
            <TextField
              label="Длительность, минут (необязательно)"
              value={estimate}
              onChangeText={setEstimate}
              placeholder="Например, 30"
              keyboardType="number-pad"
            />
            <TextField
              label="Время выполнения (необязательно)"
              value={scheduledTime}
              onChangeText={setScheduledTime}
              placeholder="ЧЧ:ММ"
              keyboardType="numbers-and-punctuation"
              maxLength={5}
            />
            <Button onPress={createPersonalTask} loading={savingTask} disabled={!title.trim()}>
              Добавить в календарь
            </Button>
            <Button variant="ghost" onPress={() => setModalVisible(false)}>Отмена</Button>
          </View>
        </View>
      </Modal>
      <MonthCalendarModal
        visible={monthPickerVisible}
        value={selectedDate}
        onSelect={(value) => { setSelectedDate(value); setWeekStart(mondayOf(parseDate(value))); }}
        onClose={() => setMonthPickerVisible(false)}
        title="Перейти к дате"
      />
    </Page>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, paddingTop: 10, paddingBottom: 0, gap: spacing.md },
  content: { paddingBottom: 30, gap: spacing.lg },
  weekNavigation: { flexDirection: "row", alignItems: "center", justifyContent: "space-between" },
  weekArrow: {
    width: 40, height: 40, borderRadius: 14, backgroundColor: colors.surface,
    borderWidth: 1, borderColor: colors.line, alignItems: "center", justifyContent: "center",
  },
  weekArrowText: { color: colors.primary, fontSize: 28, lineHeight: 31, marginTop: -3 },
  weekTitleWrap: { alignItems: "center", gap: 2, flex: 1 },
  todayButton: { backgroundColor: colors.primarySoft, paddingHorizontal: 10, paddingVertical: 9, borderRadius: 12 },
  todayButtonText: { color: colors.primary, fontSize: 11, fontWeight: "700" },
  weekTitle: { color: colors.ink, fontSize: 17, fontWeight: "700", textTransform: "capitalize" },
  weekSubtitle: { color: colors.muted, fontSize: 11 },
  weekStrip: { flexDirection: "row", gap: 5 },
  dayButton: {
    flex: 1, minWidth: 0, alignItems: "center", borderRadius: 15,
    backgroundColor: colors.surface, borderWidth: 1, borderColor: colors.line,
    paddingTop: 9, paddingBottom: 8, paddingHorizontal: 2, gap: 4,
  },
  dayButtonSelected: { backgroundColor: colors.primary, borderColor: colors.primary },
  dayWeekday: { color: colors.muted, fontSize: 9, fontWeight: "700" },
  dayNumber: { color: colors.ink, fontSize: 17, fontWeight: "700" },
  dayTextSelected: { color: colors.white },
  dayLoadTrack: { height: 4, width: "80%", borderRadius: 2, backgroundColor: colors.surfaceMuted, overflow: "hidden" },
  dayLoadTrackSelected: { backgroundColor: "#64866F" },
  dayLoadFill: { height: 4, borderRadius: 2, backgroundColor: colors.accent },
  dayLoadOverloaded: { backgroundColor: colors.danger },
  dayLoadText: { minHeight: 11, color: colors.muted, fontSize: 8, fontWeight: "600" },
  loadCard: { backgroundColor: colors.primary, borderColor: colors.primary, padding: 18, gap: 13 },
  loadHeader: { flexDirection: "row", alignItems: "center", justifyContent: "space-between" },
  loadHeading: { flex: 1, gap: 6 },
  loadEyebrow: { color: "#C9D9CD", fontSize: 10, fontWeight: "700", letterSpacing: 1.2 },
  selectedDate: { color: colors.white, fontSize: 18, fontWeight: "700", textTransform: "capitalize" },
  loadNumber: { minWidth: 56, alignItems: "center" },
  loadNumberValue: { color: colors.white, fontSize: 24, fontWeight: "700" },
  loadNumberLabel: { color: "#D6E4D9", fontSize: 9 },
  loadTrack: { height: 8, borderRadius: 4, backgroundColor: "#64866F", overflow: "hidden" },
  loadFill: { height: 8, borderRadius: 4, backgroundColor: "#F1D4AA" },
  loadFillOverloaded: { backgroundColor: "#F0A39B" },
  loadFooter: { flexDirection: "row", justifyContent: "space-between" },
  loadMeta: { color: "#D6E4D9", fontSize: 11 },
  overloadText: { color: "#FFE1DC", fontSize: 11, lineHeight: 16 },
  sectionHeader: { flexDirection: "row", alignItems: "center", justifyContent: "space-between" },
  sectionTitle: { color: colors.ink, fontSize: 19, fontWeight: "700" },
  sectionSubtitle: { color: colors.muted, fontSize: 11, marginTop: 2 },
  itemCard: { flexDirection: "row", alignItems: "center", gap: 11, padding: 14 },
  itemCardDone: { opacity: 0.52 },
  check: {
    width: 24, height: 24, borderRadius: 8, borderWidth: 1.5, borderColor: "#C9CEC8",
    alignItems: "center", justifyContent: "center",
  },
  checkDone: { backgroundColor: colors.primary, borderColor: colors.primary },
  checkmark: { color: colors.white, fontSize: 14, fontWeight: "700" },
  itemCopy: { flex: 1, gap: 3 },
  itemTitle: { color: colors.ink, fontSize: 14, fontWeight: "700" },
  itemTitleDone: { color: colors.muted, textDecorationLine: "line-through" },
  itemSubtitle: { color: colors.muted, fontSize: 11 },
  itemTime: { color: colors.primary, fontSize: 10, fontWeight: "600" },
  itemDeadline: { color: colors.accent, fontSize: 10 },
  itemMinutes: { color: colors.primary, fontSize: 11, fontWeight: "700" },
  errorCard: { borderColor: colors.dangerSoft },
  errorText: { color: colors.danger, fontSize: 13, lineHeight: 19 },
  footerNote: { color: colors.muted, fontSize: 11, lineHeight: 17, paddingHorizontal: 2 },
  modalBackdrop: { flex: 1, justifyContent: "flex-end", backgroundColor: "rgba(22, 32, 27, 0.35)" },
  modalCard: {
    backgroundColor: colors.background, borderTopLeftRadius: 26, borderTopRightRadius: 26,
    padding: 22, paddingBottom: 34, gap: spacing.md,
  },
  modalTitle: { color: colors.ink, fontSize: 21, fontWeight: "700" },
  modalSubtitle: { color: colors.muted, fontSize: 13, textTransform: "capitalize" },
});
