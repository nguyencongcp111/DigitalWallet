import type {
  Account, Bank, LinkedBankAccount, MonthTotal, NotificationList, OtpIssued, OtpStatus, Page, ProfileUpdate, Recipient, TokenResponse,
  Transaction, Wallet,
} from '../types';

const TOKEN_KEY = 'dw.token';

export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string) {
    super(message);
  }
}

export const tokenStore = {
  get: () => localStorage.getItem(TOKEN_KEY),
  set: (t: string) => localStorage.setItem(TOKEN_KEY, t),
  clear: () => localStorage.removeItem(TOKEN_KEY),
};

let onUnauthorized: () => void = () => {};
export function setUnauthorizedHandler(fn: () => void) {
  onUnauthorized = fn;
}

async function request<T>(method: string, path: string, body?: unknown, headers: Record<string, string> = {}): Promise<T> {
  const token = tokenStore.get();
  let res: Response;
  try {
    res = await fetch(`/api${path}`, {
      method,
      headers: {
        ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
        ...headers,
      },
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
  } catch {
    throw new ApiError(0, 'NETWORK_ERROR', 'Không kết nối được tới máy chủ');
  }
  const text = await res.text();
  const data = text ? safeJson(text) : null;
  if (!res.ok) {
    if (res.status === 401 && token) onUnauthorized();
    throw new ApiError(res.status, data?.code ?? 'ERROR', data?.message ?? `Lỗi ${res.status}`);
  }
  return data as T;
}

function safeJson(text: string) {
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

export const api = {
  register: (b: { fullName: string; dob?: string; email: string; phoneNumber?: string; password: string }) =>
    request<TokenResponse>('POST', '/auth/register', b),
  login: (email: string, password: string) => request<TokenResponse>('POST', '/auth/login', { email, password }),
  me: () => request<Account>('GET', '/auth/me'),
  updateMe: (b: { fullName: string; dob?: string; phoneNumber?: string; email?: string }) =>
    request<ProfileUpdate>('PUT', '/auth/me', b),
  /** Revokes every older token and returns a fresh one (audit BH-11). */
  changePassword: (currentPassword: string, newPassword: string) =>
    request<{ message: string; accessToken: string }>('POST', '/auth/me/password', { currentPassword, newPassword }),
  /** Server-side logout of the given token (audit BH-11); best effort, never triggers the 401 handler. */
  logout: (token: string) =>
    fetch('/api/auth/logout', { method: 'POST', headers: { Authorization: `Bearer ${token}` } }).catch(() => undefined),
  requestEmailOtp: (key: string) => request<OtpIssued>('POST', '/auth/verify-email/otp', undefined, { 'Idempotency-Key': key }),
  emailOtpStatus: () => request<OtpStatus>('GET', '/auth/verify-email/otp'),
  verifyEmail: (code: string) => request<Account>('POST', '/auth/verify-email', { code }),

  notifications: (limit = 20) => request<NotificationList>('GET', `/notifications?limit=${limit}`),
  readNotification: (id: string) => request<unknown>('POST', `/notifications/${id}/read`),
  readAllNotifications: () => request<unknown>('POST', '/notifications/read-all'),

  wallet: () => request<Wallet>('GET', '/wallets/me'),

  lookupRecipient: (walletNumber: string) =>
    request<Recipient>('GET', `/transfers/recipient?walletNumber=${encodeURIComponent(walletNumber)}`),
  createTransfer: (key: string, b: { receiverWalletNumber: string; amount: number; description?: string }) =>
    request<Transaction>('POST', '/transfers', b, { 'Idempotency-Key': key }),
  createDeposit: (key: string, b: { linkedBankAccountId: string; amount: number; description?: string }) =>
    request<Transaction>('POST', '/deposits', b, { 'Idempotency-Key': key }),
  verifyOtp: (id: string, otp: string) => request<Transaction>('POST', `/transactions/${id}/otp/verify`, { otp }),
  resendOtp: (id: string, key: string) =>
    request<Transaction>('POST', `/transactions/${id}/otp/resend`, undefined, { 'Idempotency-Key': key }),
  /** Step-up by re-entering the password (audit BH-07). */
  stepUp: (id: string, password: string) =>
    request<Transaction>('POST', `/transactions/${id}/step-up`, { method: 'PASSWORD', password, confirmed: true }),
  cancel: (id: string) => request<Transaction>('POST', `/transactions/${id}/cancel`),
  transactions: (page = 0, size = 20, type?: string) =>
    request<Page<Transaction>>('GET', `/transactions?page=${page}&size=${size}${type ? `&type=${type}` : ''}`),
  /** Newest month first, always `months` entries. */
  summary: (months: number) => request<MonthTotal[]>('GET', `/transactions/summary?months=${months}`),
  transaction: (id: string) => request<Transaction>('GET', `/transactions/${id}`),

  banks: () => request<Bank[]>('GET', '/banks'),
  bankAccounts: () => request<LinkedBankAccount[]>('GET', '/bank-accounts'),
  linkBankAccount: (bankCode: string, accountNumber: string) =>
    request<LinkedBankAccount>('POST', '/bank-accounts', { bankCode, accountNumber }),
  unlinkBankAccount: (id: string) => request<{ message: string }>('DELETE', `/bank-accounts/${id}`),
  makeDefault: (id: string) => request<LinkedBankAccount>('POST', `/bank-accounts/${id}/default`),
};
