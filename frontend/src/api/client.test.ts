import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError, loadSession, onSessionChange, request, saveSession } from './client';
import type { Session } from './types';

function session(expiresAt: string): Session {
  return {
    accessToken: 'token-123',
    tokenType: 'Bearer',
    expiresAt,
    user: { id: 'u1', email: 'buyer@example.com', displayName: 'Buyer', role: 'USER' },
  };
}

const TOMORROW = new Date(Date.now() + 86_400_000).toISOString();
const YESTERDAY = new Date(Date.now() - 86_400_000).toISOString();

function respondWith(status: number, body?: unknown, headers: Record<string, string> = {}) {
  const fetchMock = vi.fn(async () =>
    new Response(body === undefined ? null : JSON.stringify(body), {
      status,
      headers: { 'Content-Type': 'application/json', ...headers },
    }),
  );
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
}

afterEach(() => vi.unstubAllGlobals());

describe('session storage', () => {
  it('round-trips a session and notifies listeners', () => {
    const seen: (Session | null)[] = [];
    const stop = onSessionChange((s) => seen.push(s));

    saveSession(session(TOMORROW));
    expect(loadSession()?.user.email).toBe('buyer@example.com');
    saveSession(null);
    expect(loadSession()).toBeNull();
    stop();

    expect(seen.map((s) => s?.accessToken ?? null)).toEqual(['token-123', null]);
  });

  it('treats an expired session as signed out', () => {
    saveSession(session(YESTERDAY));
    expect(loadSession()).toBeNull();
  });
});

describe('request', () => {
  it('sends the bearer token, JSON body and extra headers', async () => {
    saveSession(session(TOMORROW));
    const fetchMock = respondWith(201, { id: 'order-1' });

    const result = await request<{ id: string }>('/events/e1/holds', {
      method: 'POST',
      body: { seatIds: [1, 2] },
      headers: { 'Idempotency-Key': 'key-1' },
    });

    expect(result).toEqual({ id: 'order-1' });
    const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toBe('/api/v1/events/e1/holds');
    expect(init.method).toBe('POST');
    expect(init.body).toBe('{"seatIds":[1,2]}');
    expect(init.headers).toMatchObject({
      Authorization: 'Bearer token-123',
      'Content-Type': 'application/json',
      'Idempotency-Key': 'key-1',
    });
  });

  it('turns a problem response into an ApiError carrying the code and field errors', async () => {
    respondWith(400, {
      title: 'Bad Request',
      detail: 'Request validation failed',
      code: 'VALIDATION_FAILED',
      errors: { email: 'must be a well-formed email address' },
    });

    const error = await request('/auth/register', { method: 'POST', body: {} }).catch((e: unknown) => e);

    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({
      status: 400,
      code: 'VALIDATION_FAILED',
      message: 'Request validation failed',
      fieldErrors: { email: 'must be a well-formed email address' },
    });
  });

  it('reads Retry-After from a rate-limit response', async () => {
    respondWith(429, { code: 'RATE_LIMITED', detail: 'Too many requests' }, { 'Retry-After': '7' });

    const error = await request('/events/e1/holds', { method: 'POST', body: {} }).catch((e: unknown) => e);

    expect(error).toMatchObject({ code: 'RATE_LIMITED', retryAfterSeconds: 7 });
  });

  it('signs the user out when the server rejects their token', async () => {
    saveSession(session(TOMORROW));
    respondWith(401);

    const error = await request('/orders').catch((e: unknown) => e);

    expect(error).toMatchObject({ status: 401, code: 'UNAUTHORIZED' });
    expect(loadSession()).toBeNull();
  });

  it('reports an unreachable server as a NETWORK error rather than a crash', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')));

    const error = await request('/events').catch((e: unknown) => e);

    expect(error).toMatchObject({ status: 0, code: 'NETWORK' });
  });
});
