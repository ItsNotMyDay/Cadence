import { useEffect, useMemo, useState } from "react";
import { Modal, Pressable, StyleSheet, Text, View } from "react-native";

import { colors } from "@/theme/colors";
import { spacing } from "@/theme/spacing";

const WEEKDAYS = ["ПН", "ВТ", "СР", "ЧТ", "ПТ", "СБ", "ВС"];

function keyOf(value: Date): string {
  return value.getFullYear() + "-" +
    String(value.getMonth() + 1).padStart(2, "0") + "-" +
    String(value.getDate()).padStart(2, "0");
}

function parseKey(value: string): Date | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value);
  if (!match) return null;
  const parsed = new Date(Number(match[1]), Number(match[2]) - 1, Number(match[3]));
  return keyOf(parsed) === value ? parsed : null;
}

function monthTitle(value: Date): string {
  return new Intl.DateTimeFormat("ru-RU", { month: "long", year: "numeric" }).format(value);
}

export function MonthCalendarModal({
  visible,
  value,
  onSelect,
  onClose,
  title = "Выберите дату",
}: {
  visible: boolean;
  value: string;
  onSelect: (date: string) => void;
  onClose: () => void;
  title?: string;
}) {
  const initial = parseKey(value) ?? new Date();
  const [month, setMonth] = useState(() => new Date(initial.getFullYear(), initial.getMonth(), 1));

  useEffect(() => {
    if (visible) {
      const selected = parseKey(value) ?? new Date();
      setMonth(new Date(selected.getFullYear(), selected.getMonth(), 1));
    }
  }, [visible, value]);

  const cells = useMemo(() => {
    const first = new Date(month.getFullYear(), month.getMonth(), 1);
    const offset = (first.getDay() + 6) % 7;
    return Array.from({ length: 42 }, (_, index) =>
      new Date(month.getFullYear(), month.getMonth(), index - offset + 1),
    );
  }, [month]);

  const todayKey = keyOf(new Date());

  return (
    <Modal visible={visible} transparent animationType="fade" onRequestClose={onClose}>
      <View style={styles.backdrop}>
        <View style={styles.panel}>
          <View style={styles.header}>
            <Text style={styles.title}>{title}</Text>
            <Pressable onPress={onClose} hitSlop={12}><Text style={styles.close}>✕</Text></Pressable>
          </View>
          <View style={styles.monthNavigation}>
            <Pressable
              accessibilityRole="button"
              onPress={() => setMonth((current) => new Date(current.getFullYear(), current.getMonth() - 1, 1))}
              style={styles.arrow}
            ><Text style={styles.arrowText}>‹</Text></Pressable>
            <Text style={styles.monthTitle}>{monthTitle(month)}</Text>
            <Pressable
              accessibilityRole="button"
              onPress={() => setMonth((current) => new Date(current.getFullYear(), current.getMonth() + 1, 1))}
              style={styles.arrow}
            ><Text style={styles.arrowText}>›</Text></Pressable>
          </View>
          <View style={styles.grid}>
            {WEEKDAYS.map((day) => <Text key={day} style={styles.weekday}>{day}</Text>)}
            {cells.map((date) => {
              const key = keyOf(date);
              const inMonth = date.getMonth() === month.getMonth();
              const selected = key === value;
              const today = key === todayKey;
              return (
                <Pressable
                  key={key}
                  onPress={() => { onSelect(key); onClose(); }}
                  style={[
                    styles.day,
                    selected ? styles.daySelected : null,
                    today && !selected ? styles.dayToday : null,
                  ]}
                >
                  <Text style={[
                    styles.dayText,
                    !inMonth ? styles.dayOutside : null,
                    selected ? styles.dayTextSelected : null,
                  ]}>{date.getDate()}</Text>
                </Pressable>
              );
            })}
          </View>
          <View style={styles.footer}>
            <Pressable onPress={() => { onSelect(todayKey); onClose(); }}>
              <Text style={styles.todayAction}>Сегодня</Text>
            </Pressable>
            <Pressable onPress={onClose}>
              <Text style={styles.cancelAction}>Отмена</Text>
            </Pressable>
          </View>
        </View>
      </View>
    </Modal>
  );
}

export function DatePickerField({
  label,
  value,
  onChange,
  hint,
  placeholder = "Выбрать дату",
}: {
  label: string;
  value: string;
  onChange: (date: string) => void;
  hint?: string;
  placeholder?: string;
}) {
  const [visible, setVisible] = useState(false);
  const parsed = parseKey(value);
  const display = parsed
    ? new Intl.DateTimeFormat("ru-RU", { day: "numeric", month: "long", year: "numeric" }).format(parsed)
    : placeholder;

  return (
    <View style={styles.field}>
      <Text style={styles.fieldLabel}>{label}</Text>
      <Pressable
        accessibilityRole="button"
        onPress={() => setVisible(true)}
        style={styles.fieldButton}
      >
        <Text style={[styles.fieldValue, !value ? styles.fieldPlaceholder : null]}>{display}</Text>
        <Text style={styles.calendarGlyph}>▦</Text>
      </Pressable>
      {value ? (
        <Pressable onPress={() => onChange("")} style={styles.clearButton}>
          <Text style={styles.clearText}>Очистить дату</Text>
        </Pressable>
      ) : null}
      {hint ? <Text style={styles.hint}>{hint}</Text> : null}
      <MonthCalendarModal
        visible={visible}
        value={value}
        onSelect={onChange}
        onClose={() => setVisible(false)}
      />
    </View>
  );
}

const styles = StyleSheet.create({
  backdrop: { flex: 1, justifyContent: "center", padding: 20, backgroundColor: "rgba(22,32,27,0.42)" },
  panel: { backgroundColor: colors.background, borderRadius: 24, padding: 18, gap: spacing.md },
  header: { flexDirection: "row", alignItems: "center", justifyContent: "space-between" },
  title: { color: colors.ink, fontSize: 18, fontWeight: "700" },
  close: { color: colors.muted, fontSize: 20, padding: 3 },
  monthNavigation: { flexDirection: "row", alignItems: "center", justifyContent: "space-between" },
  arrow: { width: 38, height: 38, borderRadius: 12, backgroundColor: colors.surfaceMuted, alignItems: "center", justifyContent: "center" },
  arrowText: { color: colors.primary, fontSize: 27, lineHeight: 30, marginTop: -3 },
  monthTitle: { color: colors.ink, fontSize: 16, fontWeight: "700", textTransform: "capitalize" },
  grid: { flexDirection: "row", flexWrap: "wrap" },
  weekday: { width: "14.2857%", textAlign: "center", color: colors.muted, fontSize: 10, fontWeight: "700", paddingVertical: 8 },
  day: { width: "14.2857%", aspectRatio: 1, alignItems: "center", justifyContent: "center", borderRadius: 14 },
  daySelected: { backgroundColor: colors.primary },
  dayToday: { borderWidth: 1, borderColor: colors.accent },
  dayText: { color: colors.ink, fontSize: 14, fontWeight: "600" },
  dayOutside: { color: "#B7BDB7" },
  dayTextSelected: { color: colors.white },
  footer: { flexDirection: "row", justifyContent: "space-between", paddingTop: 4 },
  todayAction: { color: colors.primary, fontWeight: "700", fontSize: 13 },
  cancelAction: { color: colors.muted, fontWeight: "600", fontSize: 13 },
  field: { gap: 7 },
  fieldLabel: { color: colors.ink, fontSize: 13, fontWeight: "600" },
  fieldButton: { minHeight: 52, borderRadius: 14, borderWidth: 1, borderColor: colors.line, backgroundColor: colors.surface, paddingHorizontal: 15, flexDirection: "row", alignItems: "center", justifyContent: "space-between" },
  fieldValue: { color: colors.ink, fontSize: 15 },
  fieldPlaceholder: { color: colors.muted },
  calendarGlyph: { color: colors.primary, fontSize: 20 },
  clearButton: { alignSelf: "flex-start", paddingVertical: 1 },
  clearText: { color: colors.muted, fontSize: 11 },
  hint: { color: colors.muted, fontSize: 12, lineHeight: 17 },
});
