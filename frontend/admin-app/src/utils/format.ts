import type { Group, Label, Level, Verdict } from '../types';

const integer = new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 0 });
const oneDecimal = new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 1 });
const twoDecimals = new Intl.NumberFormat('vi-VN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });

export const count = (v: number) => integer.format(v);
export const money = (v: number) => `${new Intl.NumberFormat('vi-VN').format(v)}\u00a0₫`;
export const decimal = (v: number) => oneDecimal.format(v);
/** For a ratio: something small is not nothing. */
export const times = (v: number) => (v >= 1 ? `Gấp ${decimal(v)} lần` : v < 0.05 ? 'Dưới 0,1 lần' : `Bằng ${decimal(v)} lần`);
export const score = (v: number) => twoDecimals.format(v);

const two = (n: number) => String(n).padStart(2, '0');
export const time = (iso: string) => {
  const d = new Date(iso);
  return `${two(d.getHours())}:${two(d.getMinutes())}`;
};
const dayMonth = (d: Date) => `${two(d.getDate())}/${two(d.getMonth() + 1)}`;
export const dateTime = (iso: string) => {
  const d = new Date(iso);
  return `${time(iso)}, ${dayMonth(d)}/${d.getFullYear()}`;
};
export const dateTimeSeconds = (iso: string) => {
  const d = new Date(iso);
  return `${time(iso)}:${two(d.getSeconds())}, ${dayMonth(d)}/${d.getFullYear()}`;
};
export const shortDateTime = (iso: string) => `${dayMonth(new Date(iso))}, ${time(iso)}`;

const WEEKDAY = ['Chủ nhật', 'Thứ hai', 'Thứ ba', 'Thứ tư', 'Thứ năm', 'Thứ sáu', 'Thứ bảy'];
/** "Hôm nay, 29/12", "Hôm qua, 28/12", "Chủ nhật, 27/12"; the year only when it is another one. */
export const day = (iso: string) => {
  const d = new Date(iso);
  const now = new Date();
  const midnight = (x: Date) => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime();
  const ago = Math.round((midnight(now) - midnight(d)) / 86_400_000);
  const name = ago === 0 ? 'Hôm nay' : ago === 1 ? 'Hôm qua' : WEEKDAY[d.getDay()];
  return `${name}, ${dayMonth(d)}${d.getFullYear() === now.getFullYear() ? '' : `/${d.getFullYear()}`}`;
};

export const duration = (minutes: number) => {
  const m = Math.max(0, Math.floor(minutes));
  if (m < 1) return 'dưới 1 phút';
  if (m < 60) return `${m} phút`;
  if (m < 48 * 60) return `${Math.floor(m / 60)} giờ`;
  return `${integer.format(Math.floor(m / 1440))} ngày`;
};
export const ago = (iso: string) => `${duration((Date.now() - new Date(iso).getTime()) / 60_000)} trước`;

export const LABEL: Record<Label, string> = { FRAUD: 'Gian lận', NORMAL: 'Bình thường', UNSURE: 'Chưa rõ' };
export const LEVEL: Record<Level, string> = { LOW: 'Thấp', MEDIUM: 'Trung bình', HIGH: 'Cao' };
export const VERDICT: Record<Verdict, string> = {
  HIT: 'Báo đúng', FALSE_ALARM: 'Báo nhầm', MISS: 'Bỏ sót', CLEAR: 'Đúng khi không báo',
};
export const GROUP_FILTER: Record<Group, string> = { DISAGREE: 'Bất đồng', BOTH_HIGH: 'Cùng báo', CONTROL: 'Mẫu đối chứng' };
export const GROUP: Record<Group, string> = {
  DISAGREE: 'Bộ luật và mô hình bất đồng',
  BOTH_HIGH: 'Cả hai bên cùng báo mức Cao',
  CONTROL: 'Mẫu đối chứng: không bên nào báo mức Cao',
};

/** "wallet-rf:1.1.0" -> "Mô hình 1.1.0" */
export const modelLabel = (name: string) => `Mô hình ${name.slice(name.lastIndexOf(':') + 1)}`;

export const ending = (status: string, stepUp: boolean) => {
  switch (status) {
    case 'COMPLETED':
      return stepUp ? 'Giao dịch hoàn tất sau khi người gửi xác thực bổ sung.' : 'Giao dịch hoàn tất, không cần xác thực bổ sung.';
    case 'PENDING_STEP_UP': return 'Giao dịch đang chờ người gửi xác thực bổ sung.';
    case 'CANCELLED': return 'Người gửi đã huỷ giao dịch.';
    case 'EXPIRED': return 'Giao dịch hết hạn trước khi hoàn tất.';
    case 'FAILED': return 'Giao dịch thất bại.';
    case 'NEEDS_REVIEW': return 'Giao dịch đang chờ kiểm tra thủ công.';
    default: return 'Giao dịch đang được xử lý.';
  }
};

const REASON: Record<string, string> = {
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
  MODEL_ERROR: 'Mô hình lỗi, đã dùng bộ luật',
  ML_AMOUNT: 'Số tiền',
  ML_FEE: 'Phí giao dịch',
  ML_SENDER_BALANCE: 'Số dư hiện có',
  ML_NEW_RECIPIENT: 'Người nhận mới',
  ML_TX_COUNT_LAST_HOUR: 'Số giao dịch trong 1 giờ',
  ML_AMOUNT_LAST24H: 'Tổng tiền chuyển trong 24 giờ',
  ML_HOUR_OF_DAY: 'Giờ giao dịch',
  ML_ACCOUNT_AGE_DAYS: 'Tuổi tài khoản',
  ML_AMOUNT_TO_AVG30D: 'Số tiền so với trung bình 30 ngày',
  ML_DISTINCT_RECIPIENTS24H: 'Số người nhận trong 24 giờ',
  ML_DISTINCT_SENDERS_TO_RECEIVER24H: 'Số người gửi tới người nhận này trong 24 giờ',
  ML_MINUTES_SINCE_LAST_DEPOSIT: 'Thời gian từ lần nạp gần nhất',
  ML_AMOUNT_TO_BALANCE: 'Tỉ lệ số tiền trên số dư',
  ML_BALANCE_MISSING: 'Không đọc được số dư',
};
export const reason = (code: string) => REASON[code] ?? code;
