import { afterEach, beforeEach, describe, it } from 'node:test';
import assert from 'node:assert/strict';
import {
  ApiError,
  api,
  getToken,
  resolveApiBaseUrl,
  setToken,
  setUnauthorizedHandler,
} from './src/api/client.js';
import { resolveLevelSelectedSlotId } from './src/utils/levels.js';
import { validateSignupPassword } from './src/utils/validation.js';

describe('Signup password validation (matches backend SignupRequest)', () => {
  it('rejects empty, too short, too long, letters-only, and digits-only passwords', () => {
    assert.match(validateSignupPassword(''), /required/i);
    assert.match(validateSignupPassword('abc1234'), /at least 8/i);
    assert.match(validateSignupPassword('a1'.repeat(51)), /at most 100/i);
    assert.match(validateSignupPassword('abcdefgh'), /letter and one digit/i);
    assert.match(validateSignupPassword('12345678'), /letter and one digit/i);
  });

  it('accepts valid passwords with letters and digits between 8 and 100 chars', () => {
    assert.equal(validateSignupPassword('TestPass123'), '');
    assert.equal(validateSignupPassword('a1bcdefg'), '');
    assert.equal(validateSignupPassword('a1'.repeat(50)), '');
  });
});

describe('Level bay selection validation', () => {
  const p2Slots = [
    { id: 41, slotNumber: 'P2-S01', status: 'OCCUPIED' },
    { id: 42, slotNumber: 'P2-S02', status: 'AVAILABLE' },
    { id: 43, slotNumber: 'P2-M01', status: 'AVAILABLE' },
  ];

  it('keeps selectedId when it is available on the target level', () => {
    assert.equal(resolveLevelSelectedSlotId(p2Slots, 43), 43);
  });

  it('resets stale selectedId from another level or occupied bay to first available bay', () => {
    assert.equal(resolveLevelSelectedSlotId(p2Slots, 5), 42);
    assert.equal(resolveLevelSelectedSlotId(p2Slots, 41), 42);
  });

  it('returns null when the target level has no available bays', () => {
    const full = [{ id: 81, slotNumber: 'P3-S01', status: 'OCCUPIED' }];
    assert.equal(resolveLevelSelectedSlotId(full, 5), null);
    assert.equal(resolveLevelSelectedSlotId([], 5), null);
  });
});

describe('API client base URL & 401 handling', () => {
  const originalFetch = globalThis.fetch;
  const originalLocalStorage = globalThis.localStorage;
  let store;

  beforeEach(() => {
    store = new Map();
    globalThis.localStorage = {
      getItem: (k) => (store.has(k) ? store.get(k) : null),
      setItem: (k, v) => store.set(k, String(v)),
      removeItem: (k) => store.delete(k),
    };
    setUnauthorizedHandler(null);
  });

  afterEach(() => {
    globalThis.fetch = originalFetch;
    globalThis.localStorage = originalLocalStorage;
    setUnauthorizedHandler(null);
  });

  it('resolves API base URL without localhost fallback in production', () => {
    assert.equal(resolveApiBaseUrl({ VITE_API_URL: undefined, PROD: true }), '');
    assert.equal(resolveApiBaseUrl({ VITE_API_URL: '  ', PROD: true }), '');
    assert.equal(resolveApiBaseUrl({ VITE_API_URL: '/', PROD: true }), '');
    assert.equal(
      resolveApiBaseUrl({ VITE_API_URL: 'https://api.example.com///', PROD: true }),
      'https://api.example.com',
    );
    assert.equal(
      resolveApiBaseUrl({ VITE_API_URL: '', PROD: false }),
      'http://localhost:4040',
    );
  });

  it('clears stale token and triggers unauthorized handler once on authenticated 401', async () => {
    setToken('expired.jwt.token');
    let calls = 0;
    setUnauthorizedHandler(() => {
      calls += 1;
    });

    globalThis.fetch = async () =>
      new Response(JSON.stringify({ error: 'Unauthorized' }), {
        status: 401,
        headers: { 'Content-Type': 'application/json' },
      });

    await assert.rejects(() => api.get('/api/vehicles'), (err) => {
      assert.ok(err instanceof ApiError);
      assert.equal(err.status, 401);
      return true;
    });

    assert.equal(getToken(), null);
    assert.equal(calls, 1);

    // Subsequent request without a token must not re-fire unauthorized handler.
    await assert.rejects(() => api.get('/api/vehicles'));
    assert.equal(calls, 1);
  });

  it('does not clear token or trigger unauthorized handler on auth:false 401', async () => {
    setToken('existing.jwt.token');
    let calls = 0;
    setUnauthorizedHandler(() => {
      calls += 1;
    });

    globalThis.fetch = async () =>
      new Response(JSON.stringify({ error: 'Unauthorized' }), {
        status: 401,
        headers: { 'Content-Type': 'application/json' },
      });

    await assert.rejects(
      () => api.post('/api/auth/login', { email: 'a@b.com', password: 'x' }, { auth: false }),
      (err) => err instanceof ApiError && err.status === 401,
    );

    assert.equal(getToken(), 'existing.jwt.token');
    assert.equal(calls, 0);
  });

  it('does not clear a newer token when an older in-flight request returns 401', async () => {
    setToken('old.jwt.token');
    let calls = 0;
    setUnauthorizedHandler(() => {
      calls += 1;
    });

    globalThis.fetch = async () => {
      // Simulate user signing in with a fresh token before the old request resolves.
      setToken('new.jwt.token');
      return new Response(JSON.stringify({ error: 'Unauthorized' }), {
        status: 401,
        headers: { 'Content-Type': 'application/json' },
      });
    };

    await assert.rejects(
      () => api.get('/api/vehicles'),
      (err) => err instanceof ApiError && err.status === 401,
    );

    assert.equal(getToken(), 'new.jwt.token');
    assert.equal(calls, 0);
  });

  it('sends checkout payment payload to check-out endpoint and surfaces backend error messages', async () => {
    setToken('active.jwt.token');
    let seenUrl = '';
    let seenInit = null;

    globalThis.fetch = async (url, init) => {
      seenUrl = url;
      seenInit = init;
      return new Response(
        JSON.stringify({ id: 42, status: 'COMPLETED', paymentStatus: 'PAID', paymentMethod: 'UPI' }),
        { status: 200, headers: { 'Content-Type': 'application/json' } },
      );
    };

    const completed = await api.post('/api/parking-sessions/42/check-out', {
      paymentMethod: 'UPI',
    });
    assert.equal(completed.paymentStatus, 'PAID');
    assert.match(seenUrl, /\/api\/parking-sessions\/42\/check-out$/);
    assert.equal(seenInit.method, 'POST');
    assert.equal(seenInit.headers.Authorization, 'Bearer active.jwt.token');
    assert.equal(seenInit.body, JSON.stringify({ paymentMethod: 'UPI' }));

    globalThis.fetch = async () =>
      new Response(JSON.stringify({ error: 'Payment method is required (UPI, CARD or CASH)' }), {
        status: 400,
        headers: { 'Content-Type': 'application/json' },
      });

    await assert.rejects(
      () => api.post('/api/parking-sessions/42/check-out', {}),
      (err) => err instanceof ApiError && err.status === 400 && /Payment method/i.test(err.message),
    );
  });
});
