import { useEffect, useState } from "react";
import {
  Modal,
  Pressable,
  RefreshControl,
  ScrollView,
  StyleSheet,
  Text,
  View,
} from "react-native";
import { router } from "expo-router";

import { Button, Card, EmptyState, LoadingState, Page, PageTitle, TextField } from "@/components/ui";
import { apiRequest } from "@/services/api/client";
import { colors } from "@/theme/colors";
import { spacing } from "@/theme/spacing";
import type { Project } from "@/types/api";

function ProjectCard({ project, onPress }: { project: Project; onPress: () => void }) {
  const statusLabel = project.status === "active"
    ? "Активный"
    : project.status === "paused"
      ? "На паузе"
      : project.status === "completed"
        ? "Завершён"
        : "В архиве";

  return (
    <Pressable onPress={onPress} style={({ pressed }) => pressed ? styles.pressed : null}>
      <Card style={styles.projectCard}>
        <View style={styles.projectTop}>
          <View style={styles.projectGlyph}><Text style={styles.projectGlyphText}>↗</Text></View>
          <Text style={[styles.status, project.status === "active" ? styles.activeStatus : null]}>
            {statusLabel}
          </Text>
        </View>
        <Text style={styles.projectTitle}>{project.title}</Text>
        {project.description ? (
          <Text numberOfLines={2} style={styles.projectDescription}>{project.description}</Text>
        ) : (
          <Text style={styles.projectDescription}>Добавьте описание, чтобы не потерять контекст.</Text>
        )}
        <View style={styles.projectFooter}>
          <Text style={styles.projectDate}>
            {project.start_date ? "С " + project.start_date + " · " : ""}{project.target_date ? "До " + project.target_date : "Без срока"}
          </Text>
          <Text style={styles.openArrow}>Открыть  →</Text>
        </View>
      </Card>
    </Pressable>
  );
}

export default function ProjectsScreen() {
  const [projects, setProjects] = useState<Project[]>([]);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [modalVisible, setModalVisible] = useState(false);
  const [title, setTitle] = useState("");
  const [description, setDescription] = useState("");
  const [startDate, setStartDate] = useState("");
  const [targetDate, setTargetDate] = useState("");
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");

  async function loadProjects() {
    try {
      setError("");
      const data = await apiRequest<Project[]>("/projects");
      setProjects(data);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "Не удалось загрузить проекты.");
    } finally {
      setLoading(false);
      setRefreshing(false);
    }
  }

  useEffect(() => {
    loadProjects().catch(() => undefined);
  }, []);

  async function createProject() {
    setSaving(true);
    setError("");
    try {
      const project = await apiRequest<Project>("/projects", {
        method: "POST",
        body: JSON.stringify({
          title: title.trim(),
          description: description.trim() || null,
          start_date: startDate.trim() || null,
          target_date: targetDate.trim() || null,
        }),
      });
      setProjects((current) => [project, ...current]);
      setModalVisible(false);
      setTitle("");
      setDescription("");
      setStartDate("");
      setTargetDate("");
      router.push({ pathname: "/projects/[projectId]", params: { projectId: project.id } });
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "Не удалось создать проект.");
    } finally {
      setSaving(false);
    }
  }

  if (loading) {
    return <LoadingState label="Загружаем проекты..." />;
  }

  return (
    <Page scroll={false} contentStyle={styles.page}>
      <View style={styles.header}>
        <PageTitle
          eyebrow="ВАШИ ЦЕЛИ"
          title="Проекты"
          subtitle="Соберите большие планы в понятные шаги."
        />
        <Button onPress={() => setModalVisible(true)}>＋ Новый проект</Button>
      </View>

      <ScrollView
        contentContainerStyle={styles.list}
        showsVerticalScrollIndicator={false}
        refreshControl={
          <RefreshControl
            refreshing={refreshing}
            onRefresh={() => {
              setRefreshing(true);
              loadProjects().catch(() => setRefreshing(false));
            }}
            tintColor={colors.primary}
          />
        }
      >
        {error ? <Text style={styles.error}>{error}</Text> : null}
        {projects.length === 0 ? (
          <Card>
            <EmptyState
              title="Начните с одной цели"
              description="Создайте первый проект. Потом мы разложим его на небольшие действия и добавим в расписание."
              action={<Button onPress={() => setModalVisible(true)}>Создать проект</Button>}
            />
          </Card>
        ) : projects.map((project) => (
          <ProjectCard
            key={project.id}
            project={project}
            onPress={() => router.push({
              pathname: "/projects/[projectId]",
              params: { projectId: project.id },
            })}
          />
        ))}
        <Text style={styles.bottomHint}>
          Маленькие шаги складываются в большой результат.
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
            <View style={styles.modalHeader}>
              <Text style={styles.modalTitle}>Новый проект</Text>
              <Pressable onPress={() => setModalVisible(false)} hitSlop={12}>
                <Text style={styles.close}>✕</Text>
              </Pressable>
            </View>
            <TextField
              label="Название"
              value={title}
              onChangeText={setTitle}
              placeholder="Например, запустить свой сайт"
              autoFocus
              maxLength={160}
            />
            <TextField
              label="Описание"
              value={description}
              onChangeText={setDescription}
              placeholder="Что вы хотите получить в итоге?"
              multiline
              maxLength={10000}
            />
            <TextField
              label="Дата начала (необязательно)"
              value={startDate}
              onChangeText={setStartDate}
              placeholder="ГГГГ-ММ-ДД"
              autoCapitalize="none"
              hint="Например: 2026-12-14"
            />
            <TextField
              label="Дата окончания (необязательно)"
              value={targetDate}
              onChangeText={setTargetDate}
              placeholder="ГГГГ-ММ-ДД"
              autoCapitalize="none"
              hint="Например: 2027-03-01"
            />
            {error ? <Text style={styles.error}>{error}</Text> : null}
            <Button onPress={createProject} loading={saving} disabled={!title.trim()}>
              Создать проект
            </Button>
            <Button variant="ghost" onPress={() => setModalVisible(false)}>Отмена</Button>
          </View>
        </View>
      </Modal>
    </Page>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, paddingTop: 12, paddingBottom: 0, gap: spacing.md },
  header: { gap: spacing.sm },
  list: { gap: spacing.md, paddingBottom: 28 },
  projectCard: { gap: 12 },
  projectTop: { flexDirection: "row", alignItems: "center", justifyContent: "space-between" },
  projectGlyph: {
    width: 34, height: 34, borderRadius: 12, backgroundColor: colors.accentSoft,
    alignItems: "center", justifyContent: "center",
  },
  projectGlyphText: { color: "#A66F39", fontSize: 19, fontWeight: "700" },
  status: { color: colors.muted, fontSize: 11, fontWeight: "600" },
  activeStatus: { color: colors.success },
  projectTitle: { color: colors.ink, fontSize: 18, fontWeight: "700" },
  projectDescription: { color: colors.muted, fontSize: 13, lineHeight: 19 },
  projectFooter: {
    borderTopWidth: 1, borderTopColor: colors.line, paddingTop: 12,
    flexDirection: "row", alignItems: "center", justifyContent: "space-between",
  },
  projectDate: { color: colors.muted, fontSize: 11 },
  openArrow: { color: colors.primary, fontSize: 12, fontWeight: "700" },
  pressed: { opacity: 0.9 },
  bottomHint: { color: colors.muted, fontSize: 12, textAlign: "center", marginTop: 5 },
  error: { color: colors.danger, fontSize: 13, lineHeight: 19 },
  modalBackdrop: {
    flex: 1, justifyContent: "flex-end", backgroundColor: "rgba(22, 32, 27, 0.35)",
  },
  modalCard: {
    backgroundColor: colors.background, borderTopLeftRadius: 26, borderTopRightRadius: 26,
    padding: 22, paddingBottom: 34, gap: spacing.md,
  },
  modalHeader: { flexDirection: "row", alignItems: "center", justifyContent: "space-between" },
  modalTitle: { color: colors.ink, fontSize: 21, fontWeight: "700" },
  close: { color: colors.muted, fontSize: 20, padding: 3 },
});
