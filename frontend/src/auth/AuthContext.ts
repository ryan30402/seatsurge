import { createContext, useContext } from 'react';
import type { User } from '../api/types';

export interface AuthValue {
  user: User | null;
  signIn: (email: string, password: string) => Promise<void>;
  register: (email: string, password: string, displayName: string) => Promise<void>;
  signOut: () => void;
}

export const AuthContext = createContext<AuthValue | null>(null);

export function useAuth(): AuthValue {
  const value = useContext(AuthContext);
  if (!value) throw new Error('useAuth must be used inside <AuthProvider>');
  return value;
}

export function canOrganize(user: User | null): boolean {
  return user?.role === 'ORGANIZER' || user?.role === 'ADMIN';
}
