/* Centralized API client for the Spring Boot backend.
   In development, missing/empty VITE_API_URL falls back to http://localhost:4040.
   In production builds, VITE_API_URL is required (no localhost fallback). */

const TOKEN_KEY = 'smartpark_token';
const DEV_FALLBACK_API_URL = import.meta.env?.PROD
  ? ''
  : 'http://localhost:4040';
const MISSING_API_URL_ERROR =
  'Configuration error: VITE_API_URL is not configured. Set VITE_API_URL in your deployment environment variables and rebuild.';

export function resolveApiBaseUrl(env = import.meta.env) {
  const raw =
    typeof env?.VITE_API_URL === 'string' ? env.VITE_API_URL.trim() : '';
  const normalized = raw.replace(/\/+$/, '');
  if (normalized) return normalized;
  if (env?.PROD) return '';
  return DEV_FALLBACK_API_URL;
}

const BASE_URL = resolveApiBaseUrl();
if (!BASE_URL && import.meta.env?.PROD) {
  console.error(MISSING_API_URL_ERROR);
}

let unauthorizedHandler = null;

export function setUnauthorizedHandler(handler) {
  unauthorizedHandler = typeof handler === 'function' ? handler : null;
}

export function getToken() {
  try {
    return localStorage.getItem(TOKEN_KEY);
  } catch {
    return null;
  }
}

export function setToken(token) {
  try {
    if (token) localStorage.setItem(TOKEN_KEY, token);
    else localStorage.removeItem(TOKEN_KEY);
  } catch {
    /* ignore */
  }
}

export class ApiError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

async function request(path, { method = 'GET', body, auth = true } = {}) {
  if (!BASE_URL) {
    throw new ApiError(0, MISSING_API_URL_ERROR);
  }
  const normalizedPath = path.startsWith('/') ? path : `/${path}`;
  const headers = { 'Content-Type': 'application/json' };
  let sentToken = null;
  if (auth) {
    const token = getToken();
    if (token) {
      headers.Authorization = `Bearer ${token}`;
      sentToken = token;
    }
  }
  const res = await fetch(`${BASE_URL}${normalizedPath}`, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  let data = null;
  if (text) {
    try {
      data = JSON.parse(text);
    } catch {
      data = text;
    }
  }
  if (res.status === 401 && auth && sentToken && getToken() === sentToken) {
    setToken(null);
    unauthorizedHandler?.();
  }
  if (!res.ok) {
    const message =
      (data && typeof data === 'object' && (data.error || data.message)) ||
      (typeof data === 'string' && data) ||
      `Request failed (${res.status})`;
    throw new ApiError(res.status, message);
  }
  return data;
}

export const api = {
  get: (path, opts) => request(path, { ...opts, method: 'GET' }),
  post: (path, body, opts) =>
    request(path, { ...opts, method: 'POST', body }),
  put: (path, body, opts) => request(path, { ...opts, method: 'PUT', body }),
  delete: (path, opts) => request(path, { ...opts, method: 'DELETE' }),
};

export { BASE_URL };
