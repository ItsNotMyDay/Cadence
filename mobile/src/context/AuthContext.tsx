import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from "react";

import { apiRequest } from "@/services/api/client";
import { clearSession, readSession, saveSession } from "@/services/storage/session";
import type { TokenResponse, User } from "@/types/api";

type AuthStatus = "loading" | "signed-in" | "signed-out";

interface AuthContextValue {
  user: User | null;
  status: AuthStatus;
  signIn: (username: string, password: string) => Promise<void>;
  signOut: () => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<User | null>(null);
  const [status, setStatus] = useState<AuthStatus>("loading");

  useEffect(() => {
    let active = true;

    async function restoreSession() {
      const session = await readSession();
      if (!session.accessToken && !session.refreshToken) {
        if (active) {
          setStatus("signed-out");
        }
        return;
      }

      try {
        const currentUser = await apiRequest<User>("/auth/me");
        if (active) {
          setUser(currentUser);
          setStatus("signed-in");
        }
      } catch {
        await clearSession();
        if (active) {
          setUser(null);
          setStatus("signed-out");
        }
      }
    }

    restoreSession().catch(() => {
      if (active) {
        setStatus("signed-out");
      }
    });

    return () => {
      active = false;
    };
  }, []);

  const signIn = useCallback(async (username: string, password: string) => {
    const tokens = await apiRequest<TokenResponse>("/auth/login", {
      method: "POST",
      auth: false,
      body: JSON.stringify({ username, password }),
    });

    await saveSession(tokens.access_token, tokens.refresh_token);
    setUser(tokens.user);
    setStatus("signed-in");
  }, []);

  const signOut = useCallback(async () => {
    const session = await readSession();
    try {
      if (session.refreshToken) {
        await apiRequest<void>("/auth/logout", {
          method: "POST",
          body: JSON.stringify({ refresh_token: session.refreshToken }),
        });
      }
    } catch {
      // Local logout must still complete if the server is unreachable.
    } finally {
      await clearSession();
      setUser(null);
      setStatus("signed-out");
    }
  }, []);

  const value = useMemo(
    () => ({ user, status, signIn, signOut }),
    [user, status, signIn, signOut],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error("useAuth must be used inside AuthProvider");
  }
  return context;
}
