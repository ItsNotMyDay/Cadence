import { useEffect, useState } from "react";
import { KeyboardAvoidingView, Platform, StyleSheet, Text, View } from "react-native";
import { Redirect } from "expo-router";

import { Button, Page, TextField } from "@/components/ui";
import { useAuth } from "@/context/AuthContext";
import { getApiBaseUrl, getDefaultApiBaseUrl, setApiBaseUrl } from "@/services/api/client";
import { colors } from "@/theme/colors";
import { spacing } from "@/theme/spacing";

export default function LoginScreen() {
  const { status, signIn } = useAuth();
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [serverUrl, setServerUrl] = useState(getDefaultApiBaseUrl());
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    getApiBaseUrl().then(setServerUrl).catch(() => setServerUrl(getDefaultApiBaseUrl()));
  }, []);

  if (status === "loading") {
    return <Page><Text style={styles.muted}>Проверяем сессию...</Text></Page>;
  }
  if (status === "signed-in") {
    return <Redirect href="/(tabs)/today" />;
  }

  async function handleLogin() {
    setError("");
    setBusy(true);
    try {
      await setApiBaseUrl(serverUrl);
      await signIn(username.trim(), password);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "Не удалось войти.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <Page contentStyle={styles.content}>
      <KeyboardAvoidingView behavior={Platform.OS === "ios" ? "padding" : undefined}>
        <View style={styles.brandRow}>
          <View style={styles.brandIcon}><Text style={styles.brandIconText}>c</Text></View>
          <Text style={styles.brandName}>cadence</Text>
        </View>

        <View style={styles.intro}>
          <Text style={styles.eyebrow}>СПОКОЙНЫЙ ПЛАН НА КАЖДЫЙ ДЕНЬ</Text>
          <Text style={styles.title}>Большие цели.{"\n"}Маленькие шаги.</Text>
          <Text style={styles.subtitle}>
            Войдите, чтобы продолжить работу над своими проектами.
          </Text>
        </View>

        <View style={styles.form}>
          <TextField
            label="Логин"
            value={username}
            onChangeText={setUsername}
            placeholder="Ваш логин"
            autoCapitalize="none"
            autoCorrect={false}
            textContentType="username"
            returnKeyType="next"
          />
          <TextField
            label="Пароль"
            value={password}
            onChangeText={setPassword}
            placeholder="Не менее 10 символов"
            secureTextEntry
            textContentType="password"
            returnKeyType="done"
            onSubmitEditing={handleLogin}
          />
          <TextField
            label="Адрес сервера"
            value={serverUrl}
            onChangeText={setServerUrl}
            placeholder="http://192.168.1.10:8000/api/v1"
            autoCapitalize="none"
            autoCorrect={false}
            keyboardType="url"
            hint="На Android-эмуляторе обычно используется 10.0.2.2. На телефоне укажите IP компьютера в вашей Wi-Fi сети."
          />

          {error ? <Text style={styles.error}>{error}</Text> : null}

          <Button onPress={handleLogin} loading={busy} disabled={!username.trim() || !password}>
            Войти
          </Button>
        </View>

        <Text style={styles.footer}>
          Аккаунт создаётся на компьютере администратором Cadence.
        </Text>
      </KeyboardAvoidingView>
    </Page>
  );
}

const styles = StyleSheet.create({
  content: { flexGrow: 1, justifyContent: "center", paddingTop: 36, paddingBottom: 48 },
  brandRow: { flexDirection: "row", alignItems: "center", gap: 10, marginBottom: 48 },
  brandIcon: {
    width: 34, height: 34, borderRadius: 12, backgroundColor: colors.primary,
    alignItems: "center", justifyContent: "center",
  },
  brandIconText: { color: colors.white, fontSize: 24, fontWeight: "700", lineHeight: 28 },
  brandName: { color: colors.ink, fontSize: 21, fontWeight: "700", letterSpacing: -0.6 },
  intro: { gap: spacing.md, marginBottom: 32 },
  eyebrow: { color: colors.primary, fontSize: 10, fontWeight: "700", letterSpacing: 1.5 },
  title: { color: colors.ink, fontSize: 38, lineHeight: 44, fontWeight: "700", letterSpacing: -1.3 },
  subtitle: { color: colors.muted, fontSize: 15, lineHeight: 23, maxWidth: 300 },
  form: { gap: spacing.lg },
  error: { color: colors.danger, fontSize: 13, lineHeight: 19 },
  footer: { marginTop: 28, color: colors.muted, fontSize: 12, lineHeight: 18, textAlign: "center" },
  muted: { color: colors.muted },
});
