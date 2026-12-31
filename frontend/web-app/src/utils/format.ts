import type { TxStatus } from '../types';

const vnd = new Intl.NumberFormat('vi-VN');

export const money = (v: number | undefined | null) => `${vnd.format(Number(v ?? 0))} ₫`;

export const dateTime = (iso?: string) =>
  iso ? new Date(iso).toLocaleString('vi-VN', { hour12: false }) : '—';

export const date = (iso?: string) => (iso ? new Date(iso).toLocaleDateString('vi-VN') : '—');

export const STATUS_LABEL: Record<TxStatus, string> = {
  PENDING_OTP: 'Chờ OTP',
  OTP_VERIFIED: 'Đang đánh giá rủi ro',
  PENDING_STEP_UP: 'Chờ xác thực bổ sung',
  PROCESSING: 'Đang xử lý',
  COMPLETED: 'Thành công',
  FAILED: 'Thất bại',
  CANCELLED: 'Đã hủy',
  EXPIRED: 'Hết hạn',
  NEEDS_REVIEW: 'Đang xử lý (chờ kiểm tra)',
};

export const statusTone = (s: TxStatus) =>
  s === 'COMPLETED' ? 'ok' : s === 'FAILED' || s === 'EXPIRED' || s === 'CANCELLED' ? 'bad' : 'wait';

export const newIdempotencyKey = () =>
  typeof crypto !== 'undefined' && 'randomUUID' in crypto
    ? crypto.randomUUID()
    : `${Date.now()}-${Math.random().toString(36).slice(2)}-${Math.random().toString(36).slice(2)}`;

/** Accepts "1.500.000", "1500000", "1 500 000". */
export const parseAmount = (s: string) => Number(s.replace(/[^\d]/g, '')) || 0;
export const formatAmountInput = (s: string) => {
  const n = parseAmount(s);
  return n ? vnd.format(n) : '';
};

/** Date of birth: from 1930-01-01 up to yesterday (must be in the past). Same rule as Auth Service. */
export const DOB_MIN = '1930-01-01';
export const dobMax = () => {
  const d = new Date();
  d.setDate(d.getDate() - 1);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
};
/** Returns an error message, or null when the (optional) date of birth is valid. */
export const dobError = (dob: string): string | null => {
  if (!dob) return null;
  if (dob < DOB_MIN) return 'Năm sinh không được trước 1930';
  if (dob > dobMax()) return 'Ngày sinh phải ở trong quá khứ';
  return null;
};
