import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useMemo, useState, type ReactNode } from 'react';
import { loadSession, onSessionChange, saveSession } from '../api/client';
import { api } from '../api/endpoints';
import type { Session } from '../api/types';
import { AuthContext, type AuthValue } from './AuthContext';

export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient();
  const [session, setSession] = useState<Session | null>(() => loadSession());

  // The API client clears the session when the server rejects the token; mirror that here.
  useEffect(() => onSessionChange(setSession), []);

  const value = useMemo<AuthValue>(
    () => ({
      user: session?.user ?? null,
      signIn: async (email, password) => saveSession(await api.signIn(email, password)),
      register: async (email, password, displayName) => saveSession(await api.register(email, password, displayName)),
      signOut: () => {
        saveSession(null);
        // Cached orders belong to the account that just left.
        queryClient.clear();
      },
    }),
    [session, queryClient],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}
