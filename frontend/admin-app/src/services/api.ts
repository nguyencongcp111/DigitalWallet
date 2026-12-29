import type {
  Account, CaseDetail, CaseItem, ComparisonView, Integrity, Label, Outcome, PageOf, Reveal, StuckItem, Summary, TokenResponse,
} from '../types';

const TOKEN_KEY = 'dw.admin.token';

export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string) {
    super(message);
  }
}

export const messageOf = (e: unknown) => (e instanceof Error ? e.message : 'Đã có lỗi xảy ra');

export const tokenStore = {
  get: () => localStorage.getItem(TOKEN_KEY),
  set: (t: string) => localStorage.setItem(TOKEN_KEY, t),
  clear: () => localStorage.removeItem(TOKEN_KEY),
};

let onUnauthorized: () => void = () => {};
export function setUnauthorizedHandler(fn: () => void) {
  onUnauthorized = fn;
}

async function send(method: string, path: string, body?: unknown): Promise<string> {
  const token = tokenStore.get();
  let res: Response;
  let text: string;
  try {
    res = await fetch(`/api${path}`, {
      method,
      headers: {
        ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
    text = await res.text();
  } catch {
    throw new ApiError(0, 'NETWORK_ERROR', 'Không kết nối được tới máy chủ');
  }
  if (res.ok) return text;
  // Also without a token: another tab signed out. A late answer to an older token must not end a newer session.
  if (res.status === 401 && path !== '/auth/login' && tokenStore.get() === token) onUnauthorized();
  let error: { code?: string; message?: string } = {};
  try {
    error = JSON.parse(text);
  } catch {
    // an error page of a proxy, not JSON
  }
  throw new ApiError(res.status, error.code ?? 'ERROR', error.message ?? (res.status >= 502 ? 'Máy chủ không trả lời' : `Máy chủ báo lỗi ${res.status}`));
}

const get = async <T>(path: string) => JSON.parse(await send('GET', path)) as T;
const post = async <T>(path: string, body?: unknown) => JSON.parse(await send('POST', path, body)) as T;

export const api = {
  login: (email: string, password: string) => post<TokenResponse>('/auth/login', { email, password }),
  me: () => get<Account>('/auth/me'),
  /** Server-side logout of the given token (audit BH-11); best effort, never triggers the 401 handler. */
  logout: (token: string) =>
    fetch('/api/auth/logout', { method: 'POST', headers: { Authorization: `Bearer ${token}` } }).catch(() => undefined),

  summary: () => get<Summary>('/admin/summary'),
  cases: (query: string) => get<PageOf<CaseItem>>(`/admin/cases?${query}`),
  case: (id: string) => get<CaseDetail>(`/admin/cases/${id}`),
  label: (id: string, label: Label, note: string, correction: boolean) =>
    post<Reveal>(`/admin/cases/${id}/labels`, { label, note, correction }),
  comparison: (version: string | null) =>
    get<ComparisonView>(`/admin/comparison${version ? `?version=${encodeURIComponent(version)}` : ''}`),
  csv: () => send('GET', '/admin/labels.csv'),

  stuck: () => get<StuckItem[]>('/admin/stuck'),
  outcome: (id: string) => get<Outcome>(`/admin/stuck/${id}`),
  retry: (id: string) => post<Outcome>(`/admin/stuck/${id}/retry`),

  integrity: () => get<Integrity>('/admin/ledger/integrity'),
};
