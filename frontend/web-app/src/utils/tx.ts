import type { Transaction, TxStatus } from '../types';

/** Rules of the transaction screens. No DOM and no runtime import, so `node --test` runs this file as it is. */

const ZONE = 'Asia/Ho_Chi_Minh';
const vnd = new Intl.NumberFormat('vi-VN');
const parts = new Intl.DateTimeFormat('en-GB', {
  timeZone: ZONE, year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
});

const local = (time: string | number) => {
  const p = Object.fromEntries(parts.formatToParts(new Date(time)).map((x) => [x.type, x.value]));
  return { day: `${p.year}-${p.month}-${p.day}`, date: `${p.day}/${p.month}`, year: p.year, clock: `${p.hour}:${p.minute}` };
};

export const clock = (iso: string) => local(iso).clock;

/** Vietnamese month, the same one Payment uses for its totals. */
export const monthKey = (iso: string) => local(iso).day.slice(0, 7);

/** "Hôm nay, 14:20", "29/12, 12:08", and the year only when it is another one. */
export const when = (iso: string, now: number = Date.now()) => {
  const [t, today, yesterday] = [local(iso), local(now), local(now - 86_400_000)];
  const day = t.day === today.day ? 'Hôm nay' : t.day === yesterday.day ? 'Hôm qua' : t.year === today.year ? t.date : `${t.date}/${t.year}`;
  return `${day}, ${t.clock}`;
};

export const groupByMonth = (items: Transaction[]) => {
  const groups: { month: string; items: Transaction[] }[] = [];
  for (const t of items) {
    const month = monthKey(t.createdAt);
    const last = groups[groups.length - 1];
    if (last?.month === month) last.items.push(t);
    else groups.push({ month, items: [t] });
  }
  return groups;
};

/** New money pushes old rows to the next page; a row already shown stays where it is. */
export const mergePages = (shown: Transaction[], next: Transaction[]) => {
  const seen = new Set(shown.map((t) => t.transactionId));
  return [...shown, ...next.filter((t) => !seen.has(t.transactionId))];
};

/** Full names are stored in capitals; lists show them the way people write them. */
export const personName = (name?: string) => {
  if (!name) return 'Không rõ tên';
  if (name !== name.toLocaleUpperCase('vi')) return name;
  return name.toLocaleLowerCase('vi').replace(/(^|[\s-])(\p{L})/gu, (_, gap: string, c: string) => gap + c.toLocaleUpperCase('vi'));
};

/** Vietnamese given names come last. */
export const initial = (name: string) => (name.trim().split(/\s+/).pop() ?? '').charAt(0).toLocaleUpperCase('vi');

/** "9704 118 265" is easier to compare than ten digits in a row. */
export const walletLabel = (number = '') => number.replace(/^(\d{4})(\d{3})(\d{3})$/, '$1 $2 $3');
export const accountLabel = (masked = '') => masked.replace(/^\*+/, '•••• ');
export const bankLabel = (name?: string) => (name ?? 'ngân hàng').replace(/\s*\(mô phỏng\)$/, '');

export const counterparty = (t: Transaction) =>
  t.type === 'DEPOSIT' ? `Nạp từ ${bankLabel(t.bankAccount?.bankName)}`
    : personName(t.direction === 'OUT' ? t.receiver?.name : t.sender?.name);

export const recentRecipients = (items: Transaction[], limit = 6) => {
  const found = new Map<string, string>();
  for (const t of items) {
    const wallet = t.receiver?.walletNumber;
    if (t.type !== 'TRANSFER' || t.direction !== 'OUT' || t.status !== 'COMPLETED' || !wallet || found.has(wallet)) continue;
    found.set(wallet, personName(t.receiver?.name));
    if (found.size === limit) break;
  }
  return [...found].map(([walletNumber, name]) => ({ walletNumber, name }));
};

export const waitsForYou = (t: Transaction) => t.status === 'PENDING_OTP' || t.status === 'PENDING_STEP_UP';
export const isMoving = (t: Transaction) => t.status === 'PROCESSING' || t.status === 'OTP_VERIFIED';

/** Never while the money may still be on its way: PROCESSING and NEEDS_REVIEW must not be sent a second time. */
const SETTLED: TxStatus[] = ['COMPLETED', 'FAILED', 'EXPIRED', 'CANCELLED'];
export const canRepeat = (t: Transaction) => t.type === 'TRANSFER' && t.direction === 'OUT' && SETTLED.includes(t.status);

/** Navigation state of "Chuyển lại"; the wallet number is looked up again before anything is shown. */
export type Repeat = { walletNumber: string; amount: number; description?: string };
export const repeatOf = (t: Transaction): { repeat: Repeat } =>
  ({ repeat: { walletNumber: t.receiver?.walletNumber ?? '', amount: t.amount, description: t.description } });

export type Stage = { text: string; state: 'done' | 'now' };

export const stages = (t: Transaction): Stage[] => {
  const done = (text: string): Stage => ({ text, state: 'done' });
  const now = (text: string): Stage => ({ text, state: 'now' });
  if (t.type === 'DEPOSIT') {
    if (t.status === 'COMPLETED') return [done('Ngân hàng đã chuyển tiền'), done('Tiền đã vào ví')];
    if (!isMoving(t)) return [];
    // Without a bank reference nobody knows yet whether the bank took the money.
    return t.bankReference ? [done('Ngân hàng đã chuyển tiền'), now('Đang cộng tiền vào ví')] : [now('Đang chờ ngân hàng xác nhận')];
  }
  if (t.status === 'COMPLETED') return t.direction === 'IN' ? [done('Tiền đã vào ví')] : [done('Đã xác thực'), done('Người nhận đã nhận tiền')];
  return isMoving(t) ? [done('Đã xác thực'), now('Đang chuyển tiền')] : [];
};

type Kind = Transaction['type'];
export const LIMITS: Record<Kind, [min: number, max: number]> = { TRANSFER: [1_000, 50_000_000], DEPOSIT: [10_000, 100_000_000] };

/** The server checks again; an empty field or an unknown balance is not an error here. */
export const amountError = (kind: Kind, amount: number, balance?: number) => {
  const [min, max] = LIMITS[kind];
  if (!amount) return null;
  if (amount < min) return `Số tiền tối thiểu là ${vnd.format(min)} ₫`;
  if (amount > max) return `Số tiền tối đa là ${vnd.format(max)} ₫`;
  return kind === 'TRANSFER' && balance !== undefined && amount > balance ? 'Số dư không đủ' : null;
};

/** What a new wallet lacks before this page makes sense; anything unknown never blocks. */
export const needFirst = (kind: Kind, banks?: number, balance?: number): 'BANK' | 'DEPOSIT' | null => {
  if (kind === 'DEPOSIT') return banks === 0 ? 'BANK' : null;
  if (balance !== 0) return null;
  return banks === 0 ? 'BANK' : 'DEPOSIT';
};

/** Longer amounts use smaller type, so they never wrap or get cut (widths measured at 1024 px). */
export const amountSize = (text: string): 'full' | 'm' | 'l' | 'xl' =>
  text.length <= 12 ? 'full' : text.length === 13 ? 'm' : text.length <= 15 ? 'l' : 'xl';

export const TRANSFER_STEPS = ['Người nhận', 'Số tiền', 'Xác nhận', 'Xác thực', 'Kết quả'];
export const DEPOSIT_STEPS = ['Số tiền', 'Xác nhận', 'Xác thực', 'Kết quả'];
