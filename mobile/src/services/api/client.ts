import { Platform } from "react-native";
import * as SecureStore from "expo-secure-store";

import { clearSession, readSession, saveSession } from "@/services/storage/session";
import type { TokenResponse } from "@/types/api";

const API_URL_KEY = "cadence.api-url";
const ENV_API_URL = process.env.EXPO_PUBLIC_API_URL?.trim();

const API_REQUEST_TIMEOUT_MS = 15_000;

export class ApiError extends Error {
  constructor(
    message: string,
    public readonly status: number,
  ) {
    super(message);
    this.name = "ApiError";
  }
}

async function fetchWithTimeout(url: string, init: RequestInit): Promise<Response> {
  const controller = new AbortController();
  const timeoutId = setTimeout(() => controller.abort(), API_REQUEST_TIMEOUT_MS);

  try {
    return await fetch(url, { ...init, signal: controller.signal });
  } catch (error) {
    if (
      typeof error === "object" &&
      error !== null &&
      "name" in error &&
      error.name === "AbortError"
    ) {
      throw new ApiError(
        "Сервер не ответил за 15 секунд. Проверьте, что Cadence Backend запущен и адрес сервера указан верно.",
        0,
      );
    }

    if (error instanceof ApiError) {
      throw error;
    }

    throw new ApiError(
      "Не удалось подключиться к Cadence Backend. Проверьте, что API запущен. Для Android-эмулятора адрес обычно http://10.0.2.2:8000/api/v1.",
      0,
    );
  } finally {
    clearTimeout(timeoutId);
  }
}

export function getDefaultApiBaseUrl(): string {
  if (ENV_API_URL) {
    return normalizeApiBaseUrl(ENV_API_URL);
  }

  return Platform.OS === "android"
    ? "http://10.0.2.2:8000/api/v1"
    : "http://127.0.0.1:8000/api/v1";
}

export function normalizeApiBaseUrl(value: string): string {
  const trimmed = value.trim();
  if (!trimmed) {
    throw new Error("Укажите адрес сервера.");
  }

  let parsed: URL;
  try {
    parsed = new URL(trimmed);
  } catch {
    throw new Error("Проверьте адрес сервера. Пример: http://192.168.1.10:8000");
  }

  if (
    (parsed.protocol !== "http:" && parsed.protocol !== "https:") ||
    parsed.username ||
    parsed.password ||
    parsed.search ||
    parsed.hash
  ) {
    throw new Error("Нужен обычный HTTP(S)-адрес без логина, пароля и параметров.");
  }

  let path = parsed.pathname.replace(/\/+$/, "");
  if (!path.endsWith("/api/v1")) {
    path += "/api/v1";
  }

  return parsed.origin + path;
}

export async function getApiBaseUrl(): Promise<string> {
  const saved = await SecureStore.getItemAsync(API_URL_KEY);
  return saved || getDefaultApiBaseUrl();
}

export async function setApiBaseUrl(value: string): Promise<string> {
  const normalized = normalizeApiBaseUrl(value);
  await SecureStore.setItemAsync(API_URL_KEY, normalized);
  return normalized;
}

async function refreshAccessToken(): Promise<boolean> {
  const { refreshToken } = await readSession();
  if (!refreshToken) {
    await clearSession();
    return false;
  }

  try {
    const baseUrl = await getApiBaseUrl();
    const response = await fetchWithTimeout(baseUrl + "/auth/refresh", {
      method: "POST",
      headers: { "Content-Type": "application/json", Accept: "application/json" },
      body: JSON.stringify({ refresh_token: refreshToken }),
    });

    if (!response.ok) {
      await clearSession();
      return false;
    }

    const tokens = (await response.json()) as TokenResponse;
    await saveSession(tokens.access_token, tokens.refresh_token);
    return true;
  } catch {
    return false;
  }
}

let refreshInFlight: Promise<boolean> | null = null;

async function refreshOnce(): Promise<boolean> {
  if (!refreshInFlight) {
    refreshInFlight = refreshAccessToken().finally(() => {
      refreshInFlight = null;
    });
  }
  return refreshInFlight;
}

async function readErrorMessage(response: Response): Promise<string> {
  try {
    const payload = (await response.json()) as { detail?: unknown; message?: string };
    if (typeof payload.detail === "string") {
      return payload.detail;
    }
    if (Array.isArray(payload.detail)) {
      const first = payload.detail[0] as { msg?: string } | undefined;
      if (first?.msg) {
        return first.msg;
      }
    }
    if (typeof payload.message === "string") {
      return payload.message;
    }
  } catch {
    // The backend may return an empty or non-JSON error response.
  }
  return "Не удалось выполнить запрос. Попробуйте ещё раз.";
}

export interface ApiRequestOptions extends Omit<RequestInit, "headers"> {
  headers?: Record<string, string>;
  auth?: boolean;
}

export async function apiRequest<T>(
  path: string,
  options: ApiRequestOptions = {},
): Promise<T> {
  const { auth = true, headers: customHeaders, ...requestOptions } = options;
  const baseUrl = await getApiBaseUrl();
  let { accessToken, refreshToken } = await readSession();

  if (auth && !accessToken && refreshToken) {
    await refreshOnce();
    ({ accessToken, refreshToken } = await readSession());
  }

  const send = (token: string | null) =>
    fetchWithTimeout(baseUrl + path, {
      ...requestOptions,
      headers: {
        Accept: "application/json",
        ...(requestOptions.body ? { "Content-Type": "application/json" } : {}),
        ...customHeaders,
        ...(auth && token ? { Authorization: "Bearer " + token } : {}),
      },
    });

  let response = await send(accessToken);
  if (response.status === 401 && auth) {
    const latestSession = await readSession();
    if (latestSession.accessToken && latestSession.accessToken !== accessToken) {
      accessToken = latestSession.accessToken;
      refreshToken = latestSession.refreshToken;
      response = await send(accessToken);
    } else if (latestSession.refreshToken && (await refreshOnce())) {
      ({ accessToken } = await readSession());
      response = await send(accessToken);
    }
  }

  if (!response.ok) {
    throw new ApiError(await readErrorMessage(response), response.status);
  }

  if (response.status === 204) {
    return undefined as T;
  }
  return (await response.json()) as T;
}
