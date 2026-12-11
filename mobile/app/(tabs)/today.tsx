import { useEffect, useState } from "react";
import { Pressable, RefreshControl, ScrollView, StyleSheet, Text, View } from "react-native";

import { Button, Card, EmptyState, LoadingState, Page, PageTitle } from "@/components/ui";
import { apiRequest } from "@/services/api/client";
import { colors } from "@/theme/colors";
import { spacing } from "@/theme/spacing";
import type { CalendarDay, CalendarItem, CalendarPeriod } from "@/types/api";

function formatDate(value: string): string {
  const parts = value.split("-").map(Number);
  const localDate = new Date(parts[0], parts[1] - 1, parts[2]);
  return new Intl.DateTimeFormat("ru-RU", {
    weekday: "long",
    day: "numeric",
    month: "long",
  }).format(localDate);
}

function greeting(): string {
  const hour = new Date().getHours();
  if (hour < 11) return "Доброе утро";
  if (hour < 17) return "Добрый день";
  return "Добрый вечер";
}

export default function TodayScreen() {
  const [day, setDay] = useState<CalendarDay | null>(null);
  const [loading, setLoading] = useState(true);
  const [generating, setGenerating] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const [error, setError] = useState("");

  async function loadPlan() {
    try {
      setError("");
      const period = await apiRequest<CalendarPeriod>("/calendar?days=1");
      setDay(period.days[0] ?? null);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "Не удалось загрузить план.");
    } finally {
      setLoading(false);
      setRefreshing(false);
    }
  }

  useEffect(() => {
    loadPlan().catch(() => undefined);
  }, []);

  async function generatePlan() {
    setGenerating(true);
    setError("");
    try {
      await apiRequest("/planning/generate", {
        method: "POST",
        body: JSON.stringify({ days: 7, buffer_percent: 20 }),
      });
      await loadPlan();
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "Не удалось составить план.");
    } finally {
      setGenerating(false);
    }
  }


  async function toggleItem(item: CalendarItem) {
    try {
      setError("");
      const nextStatus = item.status === "done" ? "todo" : "done";
      if (item.kind === "personal_task") {
        await apiRequest("/calendar/tasks/" + item.id, { method: "PATCH", body: JSON.stringify({ status: nextStatus }) });
      } else if (item.task_id) {
        await apiRequest("/tasks/" + item.task_id, { method: "PATCH", body: JSON.stringify({ status: nextStatus }) });
      }
      await loadPlan();
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "Не удалось обновить задачу.");
    }
  }

  if (loading) {
    return <LoadingState label="Собираем ваш день..." />;
  }

  const hasPlan = Boolean(day && (day.capacity_minutes > 0 || day.items.length > 0));
  const progress = day && day.capacity_minutes > 0
    ? Math.min(100, Math.round((day.planned_minutes / day.capacity_minutes) * 100))
    : 0;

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
              loadPlan().catch(() => setRefreshing(false));
            }}
            tintColor={colors.primary}
          />
        }
      >
        <View style={styles.topLine}>
          <View style={styles.brand}>
            <View style={styles.brandMark}><Text style={styles.brandMarkText}>c</Text></View>
            <Text style={styles.brandText}>cadence</Text>
          </View>
          <View style={styles.statusDot} />
        </View>

        <PageTitle
          eyebrow={greeting()}
          title="Двигайтесь в своём ритме."
          subtitle={day ? formatDate(day.date) : "Ваш день начинается с одного небольшого шага."}
        />

        {error ? (
          <Card style={styles.errorCard}>
            <Text style={styles.errorText}>{error}</Text>
            <Button variant="secondary" onPress={loadPlan}>Повторить</Button>
          </Card>
        ) : null}

        {hasPlan && day ? (
          <>
            <Card style={styles.summaryCard}>
              <View style={styles.summaryHeader}>
                <View>
                  <Text style={styles.cardEyebrow}>ПЛАН НА СЕГОДНЯ</Text>
                  <Text style={styles.summaryTitle}>
                    {day.items.length === 0 ? "Свободный день" : day.items.length + " задач"}
                  </Text>
                </View>
                <View style={styles.timeBadge}>
                  <Text style={styles.timeBadgeValue}>{day.planned_minutes}</Text>
                  <Text style={styles.timeBadgeLabel}>минут</Text>
                </View>
              </View>
              <View style={styles.progressTrack}>
                <View style={[styles.progressFill, { width: progress + "%" }]} />
              </View>
              <View style={styles.summaryFooter}>
                <Text style={styles.summaryMeta}>Запланировано {day.planned_minutes} мин</Text>
                <Text style={styles.summaryMeta}>Резерв {day.buffer_minutes} мин</Text>
              </View>
            </Card>

            <View style={styles.sectionHeader}>
              <Text style={styles.sectionTitle}>Ваш фокус</Text>
              <Text style={styles.sectionMeta}>{day.free_minutes} мин свободно</Text>
            </View>

            {day.items.length > 0 ? day.items.slice().sort((a, b) => Number(a.status === "done") - Number(b.status === "done")).map((item) => {
              const done = item.status === "done";
              return (
                <Card key={item.id} style={[styles.taskCard, done ? styles.taskCardDone : null]}>
                  <Pressable
                    accessibilityRole="checkbox"
                    accessibilityState={{ checked: done }}
                    onPress={() => toggleItem(item)}
                    style={[styles.taskCheck, done ? styles.taskCheckDone : null]}
                  >
                    {done ? <Text style={styles.taskCheckmark}>✓</Text> : null}
                  </Pressable>
                  <View style={styles.taskBody}>
                    <Text style={[styles.taskTitle, done ? styles.taskTitleDone : null]}>{item.title}</Text>
                    <Text style={styles.taskProject}>{item.subtitle}</Text>
                    {item.scheduled_time ? <Text style={styles.taskTime}>В {item.scheduled_time.slice(0, 5)}</Text> : null}
                  </View>
                  {item.planned_minutes > 0 ? <Text style={styles.taskMinutes}>{item.planned_minutes} мин</Text> : null}
                </Card>
              );
            }) : (
              <EmptyState
                title="На сегодня всё спокойно"
                description="В плане пока нет задач. Можно заняться чем-то важным без спешки или отдохнуть."
              />
            )}

            <Button variant="secondary" onPress={generatePlan} loading={generating}>
              Пересоставить план на неделю
            </Button>
          </>
        ) : (
          <Card style={styles.emptyCard}>
            <EmptyState
              title="Пока нет плана на день"
              description="Cadence распределит задачи активных проектов по рабочим дням и оставит время для передышки."
              action={
                <Button onPress={generatePlan} loading={generating}>
                  Составить план на неделю
                </Button>
              }
            />
          </Card>
        )}

        <View style={styles.note}>
          <Text style={styles.noteMark}>✳</Text>
          <Text style={styles.noteText}>Не обязательно успеть всё. Важно понимать, какой следующий шаг.</Text>
        </View>
      </ScrollView>
    </Page>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, paddingTop: 12, paddingBottom: 0 },
  content: { paddingBottom: 28, gap: spacing.lg },
  topLine: { flexDirection: "row", alignItems: "center", justifyContent: "space-between" },
  brand: { flexDirection: "row", alignItems: "center", gap: 9 },
  brandMark: {
    width: 30, height: 30, borderRadius: 11, backgroundColor: colors.primary,
    alignItems: "center", justifyContent: "center",
  },
  brandMarkText: { color: colors.white, fontWeight: "700", fontSize: 20, lineHeight: 23 },
  brandText: { color: colors.ink, fontSize: 18, fontWeight: "700", letterSpacing: -0.5 },
  statusDot: { width: 8, height: 8, borderRadius: 4, backgroundColor: colors.success },
  summaryCard: { backgroundColor: colors.primary, borderColor: colors.primary, padding: 21 },
  summaryHeader: { flexDirection: "row", justifyContent: "space-between", alignItems: "center" },
  cardEyebrow: { color: "#C9D9CD", fontSize: 10, fontWeight: "700", letterSpacing: 1.2 },
  summaryTitle: { color: colors.white, fontSize: 23, fontWeight: "700", marginTop: 7 },
  timeBadge: {
    width: 62, height: 62, borderRadius: 20, backgroundColor: "#547B64",
    alignItems: "center", justifyContent: "center",
  },
  timeBadgeValue: { color: colors.white, fontSize: 21, fontWeight: "700" },
  timeBadgeLabel: { color: "#D6E4D9", fontSize: 9, marginTop: -1 },
  progressTrack: { height: 7, borderRadius: 4, backgroundColor: "#678A75", overflow: "hidden", marginTop: 22 },
  progressFill: { height: 7, borderRadius: 4, backgroundColor: "#F1D4AA" },
  summaryFooter: { flexDirection: "row", justifyContent: "space-between", marginTop: 11 },
  summaryMeta: { color: "#D6E4D9", fontSize: 11 },
  sectionHeader: { flexDirection: "row", alignItems: "baseline", justifyContent: "space-between", marginTop: 5 },
  sectionTitle: { color: colors.ink, fontSize: 19, fontWeight: "700" },
  sectionMeta: { color: colors.muted, fontSize: 12 },
  taskCard: { flexDirection: "row", alignItems: "center", padding: 14, gap: 12 },
  taskCardDone: { opacity: 0.52 },
  taskCheck: { width: 25, height: 25, borderRadius: 8, borderWidth: 1.5, borderColor: "#C9CEC8", alignItems: "center", justifyContent: "center" },
  taskCheckDone: { backgroundColor: colors.primary, borderColor: colors.primary },
  taskCheckmark: { color: colors.white, fontSize: 14, fontWeight: "700" },
  taskBullet: {
    width: 35, height: 35, borderRadius: 12, backgroundColor: colors.surfaceMuted,
    alignItems: "center", justifyContent: "center",
  },
  taskBulletText: { color: colors.primary, fontSize: 11, fontWeight: "700" },
  taskBody: { flex: 1, gap: 3 },
  taskTitle: { color: colors.ink, fontSize: 14, fontWeight: "700" },
  taskTitleDone: { color: colors.muted, textDecorationLine: "line-through" },
  taskTime: { color: colors.primary, fontSize: 10, fontWeight: "600" },
  taskProject: { color: colors.muted, fontSize: 11 },
  taskMinutes: { color: colors.primary, fontSize: 12, fontWeight: "700" },
  emptyCard: { paddingVertical: 8 },
  errorCard: { borderColor: colors.dangerSoft },
  errorText: { color: colors.danger, fontSize: 13, lineHeight: 19 },
  note: { flexDirection: "row", gap: 9, paddingHorizontal: 2, alignItems: "flex-start", marginTop: 4 },
  noteMark: { color: colors.accent, fontSize: 17 },
  noteText: { flex: 1, color: colors.muted, fontSize: 12, lineHeight: 18 },
});
