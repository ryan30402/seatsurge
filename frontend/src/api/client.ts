import type { Session } from './types';

const API_BASE = '/api/v1';
const STORAGE_KEY = 'seatsurge.session';

/**
 * A failed API call. `code` is the backend's stable machine-readable reason
 * (SEAT_UNAVAILABLE, NOT_ADMITTED, ...); branch on that, never on the message text.
 */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly fieldErrors: Record<string, string>;
  readonly retryAfterSeconds: number | null;

  constructor(
    status: number,
    code: string,
    message: string,
    fieldErrors: Record<string, string> = {},
    retryAfterSeconds: number | null = null,
  ) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
    this.fieldErrors = fieldErrors;
    this.retryAfterSeconds = retryAfterSeconds;
  }
}

// ---- session storage --------------------------------------------------------
// The token lives in localStorage so a refresh keeps you signed in. That makes it
// readable by any script on the page, which is why the app ships no third-party
// scripts and the token is short-lived. docs/ARCHITECTURE.md discusses the trade-off
// against an httpOnly cookie.

type SessionListener = (session: Session | null) => void;
const listeners = new Set<SessionListener>();

export function loadSession(): Session | null {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return null;
    const session = JSON.parse(raw) as Session;
    if (new Date(session.expiresAt).getTime() <= Date.now()) {
      localStorage.removeItem(STORAGE_KEY);
      return null;
    }
    return session;
  } catch {
    return null;
  }
}

export function saveSession(session: Session | null): void {
  try {
    if (session) localStorage.setItem(STORAGE_KEY, JSON.stringify(session));
    else localStorage.removeItem(STORAGE_KEY);
  } catch {
    // Private browsing can refuse storage; the session then lasts until the tab closes.
  }
  listeners.forEach((listener) => listener(session));
}

export function onSessionChange(listener: SessionListener): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

// ---- requests ---------------------------------------------------------------

interface RequestOptions {
  method?: 'GET' | 'POST';
  body?: unknown;
  headers?: Record<string, string>;
  signal?: AbortSignal;
}

interface ProblemBody {
  detail?: string;
  title?: string;
  code?: string;
  errors?: Record<string, string>;
}

export async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const session = loadSession();
  const headers: Record<string, string> = { Accept: 'application/json', ...options.headers };
  if (session) headers.Authorization = `Bearer ${session.accessToken}`;
  if (options.body !== undefined) headers['Content-Type'] = 'application/json';

  let response: Response;
  try {
    response = await fetch(API_BASE + path, {
      method: options.method ?? 'GET',
      headers,
      body: options.body === undefined ? undefined : JSON.stringify(options.body),
      signal: options.signal,
    });
  } catch (cause) {
    if (cause instanceof DOMException && cause.name === 'AbortError') throw cause;
    throw new ApiError(0, 'NETWORK', 'Could not reach the server. Check your connection and try again.');
  }

  if (response.ok) {
    return response.status === 204 ? (undefined as T) : ((await response.json()) as T);
  }

  // A rejected token means the session ended (expired, or the signing key rotated).
  // Dropping it here signs the user out everywhere the session is observed.
  if (response.status === 401 && session) saveSession(null);

  throw await toApiError(response);
}

async function toApiError(response: Response): Promise<ApiError> {
  let problem: ProblemBody = {};
  try {
    problem = (await response.json()) as ProblemBody;
  } catch {
    // Not every error has a JSON body (a 401 from the security filter has none).
  }
  const retryAfter = Number(response.headers.get('Retry-After'));
  return new ApiError(
    response.status,
    problem.code ?? fallbackCode(response.status),
    problem.detail ?? problem.title ?? fallbackMessage(response.status),
    problem.errors ?? {},
    Number.isFinite(retryAfter) && retryAfter > 0 ? retryAfter : null,
  );
}

function fallbackCode(status: number): string {
  if (status === 401) return 'UNAUTHORIZED';
  if (status === 403) return 'FORBIDDEN';
  if (status === 404) return 'NOT_FOUND';
  if (status === 429) return 'RATE_LIMITED';
  return 'UNEXPECTED';
}

function fallbackMessage(status: number): string {
  if (status === 401) return 'Sign in to continue.';
  if (status === 403) return 'Your account cannot do that.';
  if (status === 404) return 'That page or item does not exist.';
  if (status === 429) return 'Too many requests. Wait a moment and try again.';
  return 'Something went wrong on our side. Try again in a moment.';
}

/**
 * A fresh key for one purchase attempt. The same key is re-sent if that attempt is
 * retried, so the server can recognise the retry and return the original order
 * instead of reserving the seats twice.
 */
export function newIdempotencyKey(): string {
  return crypto.randomUUID();
}
