import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
} from 'react';
import { getToken, setToken, setUnauthorizedHandler } from '../api/client';
import { authService, parkingSessionService, userService } from '../api/services';

const AuthContext = createContext(null);

export function AuthProvider({ children }) {
  const [user, setUser] = useState(null);
  const [ready, setReady] = useState(false);

  useEffect(() => {
    setUnauthorizedHandler(() => {
      setUser(null);
    });
    return () => setUnauthorizedHandler(null);
  }, []);

  // Restore session using /api/users/me so id, name, email, and role survive reload.
  useEffect(() => {
    let cancelled = false;
    async function restore() {
      if (!getToken()) {
        setReady(true);
        return;
      }
      try {
        const me = await userService.me();
        if (!cancelled) {
          if (me) {
            setUser({
              id: me.id ?? null,
              name: me.name ?? null,
              email: me.email ?? parseEmail(getToken()),
              role: me.role ?? 'USER',
            });
          } else {
            setToken(null);
            setUser(null);
          }
        }
      } catch {
        setToken(null);
        if (!cancelled) setUser(null);
      } finally {
        if (!cancelled) setReady(true);
      }
    }
    restore();
    return () => {
      cancelled = true;
    };
  }, []);

  const login = useCallback(async (email, password) => {
    const res = await authService.login({ email, password });
    setToken(res.token);
    setUser({ id: res.id, name: res.name, email: res.email, role: res.role ?? 'USER' });
    return res;
  }, []);

  const signup = useCallback(async (name, email, password) => {
    const res = await authService.signup({ name, email, password });
    return res;
  }, []);

  const logout = useCallback(() => {
    setToken(null);
    setUser(null);
  }, []);

  const activeSession = useCallback(async () => {
    const sessions = await parkingSessionService.history();
    return (sessions ?? []).find((s) => s.status === 'ACTIVE') ?? null;
  }, []);

  const value = useMemo(
    () => ({ user, ready, login, signup, logout, activeSession }),
    [user, ready, login, signup, logout, activeSession],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

function parseEmail(token) {
  try {
    const payload = JSON.parse(atob(token.split('.')[1]));
    return payload.sub ?? null;
  } catch {
    return null;
  }
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used inside AuthProvider');
  return ctx;
}
