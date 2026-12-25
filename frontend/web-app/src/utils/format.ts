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

export const RISK_REASON_LABEL: Record<string, string> = {
  LARGE_AMOUNT: 'Số tiền lớn',
  ELEVATED_AMOUNT: 'Số tiền cao hơn thường lệ',
  BALANCE_DRAIN: 'Chuyển gần hết số dư',
  NEW_RECIPIENT: 'Người nhận mới',
  NEW_RECIPIENT_LARGE_AMOUNT: 'Số tiền lớn tới người nhận mới',
  HIGH_DAILY_VOLUME: 'Tổng giao dịch trong ngày cao',
  NEW_ACCOUNT: 'Tài khoản mới tạo',
  UNUSUAL_HOUR: 'Giờ giao dịch bất thường',
  HIGH_VELOCITY: 'Tần suất giao dịch rất cao',
  ELEVATED_VELOCITY: 'Tần suất giao dịch cao',
  LARGE_DEPOSIT: 'Nạp số tiền lớn',
  ELEVATED_DEPOSIT: 'Nạp số tiền cao',
  FDS_UNAVAILABLE: 'Hệ thống đánh giá rủi ro không phản hồi',
  FALLBACK_LARGE_AMOUNT: 'Quy tắc dự phòng: số tiền lớn',
  FALLBACK_NEW_RECIPIENT_AMOUNT: 'Quy tắc dự phòng: người nhận mới',
  FALLBACK_HIGH_VELOCITY: 'Quy tắc dự phòng: tần suất cao',
  FALLBACK_BALANCE_DRAIN: 'Quy tắc dự phòng: chuyển gần hết số dư',
  MODEL_ERROR: 'Mô hình lỗi, đã dùng bộ quy tắc',
  ML_AMOUNT: 'Mô hình: số tiền',
  ML_FEE: 'Mô hình: phí giao dịch',
  ML_SENDER_BALANCE: 'Mô hình: số dư hiện có',
  ML_NEW_RECIPIENT: 'Mô hình: người nhận mới',
  ML_TX_COUNT_LAST_HOUR: 'Mô hình: số giao dịch trong 1 giờ',
  ML_AMOUNT_LAST24H: 'Mô hình: tổng tiền chuyển trong 24 giờ',
  ML_HOUR_OF_DAY: 'Mô hình: giờ giao dịch',
  ML_ACCOUNT_AGE_DAYS: 'Mô hình: tuổi tài khoản',
  ML_AMOUNT_TO_AVG30D: 'Mô hình: số tiền so với trung bình 30 ngày',
  ML_DISTINCT_RECIPIENTS24H: 'Mô hình: số người nhận trong 24 giờ',
  ML_DISTINCT_SENDERS_TO_RECEIVER24H: 'Mô hình: số người gửi tới người nhận này trong 24 giờ',
  ML_MINUTES_SINCE_LAST_DEPOSIT: 'Mô hình: thời gian từ lần nạp gần nhất',
  ML_AMOUNT_TO_BALANCE: 'Mô hình: tỉ lệ số tiền trên số dư',
  ML_BALANCE_MISSING: 'Mô hình: không đọc được số dư',
};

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
