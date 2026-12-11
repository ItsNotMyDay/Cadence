import { useEffect, useState } from "react";
import { router } from "expo-router";
import { StyleSheet, Text, View } from "react-native";

import { Button, Card, Page, PageTitle, TextField } from "@/components/ui";
import { useAuth } from "@/context/AuthContext";
import {
  getApiBaseUrl,
  normalizeApiBaseUrl,
  setApiBaseUrl,
} from "@/services/api/client";
import { colors } from "@/theme/colors";
import { spacing } from "@/theme/spacing";

export default function SettingsScreen() {
  const { user, signOut } = useAuth();
  const [serverUrl, setServerUrl] = useState("");
  const [savingServer, setSavingServer] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    getApiBaseUrl().then(setServerUrl).catch(() => undefined);
  }, []);

  async function changeServer() {
    setError("");
    setSavingServer(true);
    try {
      const normalized = normalizeApiBaseUrl(serverUrl);
      await signOut();
      await setApiBaseUrl(normalized);
      setServerUrl(normalized);
      router.replace("/(auth)/login");
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "Не удалось изменить адрес сервера.");
    } finally {
      setSavingServer(false);
    }
  }

  async function handleSignOut() {
    await signOut();
    router.replace("/(auth)/login");
  }

  return (
    <Page>
      <PageTitle
        eyebrow="ПРОСТРАНСТВО CADENCE"
        title="Настройки"
        subtitle="Основные параметры вашего рабочего пространства."
      />

      <Card>
        <Text style={styles.cardTitle}>Профиль</Text>
        <View style={styles.profile}>
          <View style={styles.avatar}>
            <Text style={styles.avatarText}>
              {(user?.display_name || user?.username || "C").slice(0, 1).toUpperCase()}
            </Text>
          </View>
          <View style={styles.profileInfo}>
            <Text style={styles.name}>{user?.display_name || user?.username}</Text>
            <Text style={styles.meta}>@{user?.username}</Text>
            <Text style={styles.meta}>{user?.timezone}</Text>
          </View>
        </View>
      </Card>

      <Card>
        <Text style={styles.cardTitle}>Подключение к серверу</Text>
        <Text style={styles.description}>
          Cadence обращается к API на вашем компьютере. При смене адреса потребуется войти заново.
        </Text>
        <TextField
          label="Адрес API"
          value={serverUrl}
          onChangeText={setServerUrl}
          autoCapitalize="none"
          autoCorrect={false}
          keyboardType="url"
        />
        {error ? <Text style={styles.error}>{error}</Text> : null}
        <Button
          onPress={changeServer}
          loading={savingServer}
          variant="secondary"
          disabled={!serverUrl.trim()}
        >
          Сохранить и переподключиться
        </Button>
      </Card>

      <Card>
        <Text style={styles.cardTitle}>Сессия</Text>
        <Text style={styles.description}>
          Токены входа хранятся в защищённом хранилище устройства.
        </Text>
        <Button onPress={handleSignOut} variant="danger">Выйти из аккаунта</Button>
      </Card>

      <Text style={styles.version}>Cadence Mobile · 0.1.0</Text>
    </Page>
  );
}

const styles = StyleSheet.create({
  cardTitle: { color: colors.ink, fontSize: 16, fontWeight: "700" },
  profile: { flexDirection: "row", alignItems: "center", gap: spacing.md },
  avatar: {
    width: 48, height: 48, borderRadius: 17, backgroundColor: colors.primarySoft,
    alignItems: "center", justifyContent: "center",
  },
  avatarText: { color: colors.primary, fontSize: 20, fontWeight: "700" },
  profileInfo: { flex: 1, gap: 3 },
  name: { color: colors.ink, fontWeight: "700", fontSize: 15 },
  meta: { color: colors.muted, fontSize: 12 },
  description: { color: colors.muted, fontSize: 13, lineHeight: 20 },
  error: { color: colors.danger, fontSize: 13 },
  version: { color: colors.muted, textAlign: "center", fontSize: 11, marginTop: 4 },
});
