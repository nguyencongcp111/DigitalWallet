/** JSON of the admin API; names follow AdminViews in Payment. A missing field means "unknown" or "hidden". */
export type Label = 'FRAUD' | 'NORMAL' | 'UNSURE';
export type Group = 'DISAGREE' | 'BOTH_HIGH' | 'CONTROL';
export type Verdict = 'HIT' | 'FALSE_ALARM' | 'MISS' | 'CLEAR';
export type Level = 'LOW' | 'MEDIUM' | 'HIGH';

export interface Account { accountId: string; fullName: string; email: string; role: 'USER' | 'ADMIN' }
export interface TokenResponse { accessToken: string; account: Account }

export interface PageOf<T> { items: T[]; page: number; total: number }
export interface CaseItem {
  transactionId: string;
  amount: number;
  createdAt: string;
  newRecipient?: boolean;
  /** Only once the case is labelled. */
  label?: Label;
  group?: Group;
}
export interface Evidence {
  newRecipient?: boolean;
  balanceLeftPercent?: number;
  timesAverage30d?: number;
  txLastHour?: number;
  amountLast24h?: number;
  recipients24h?: number;
  sendersToReceiver24h?: number;
  accountAgeDays?: number;
  minutesSinceDeposit?: number;
}
export interface PastTransfer { at: string; amount: number; recipient: string; sameRecipient: boolean }
export interface Side { name: string; score: number; level: Level; reasons: string[]; verdict?: Verdict }
export interface LabelEntry { label: Label; blind: boolean; note?: string; at: string }
export interface Reveal { group: Group; rules: Side; model: Side; status: string; stepUp: boolean; labels: LabelEntry[] }
export interface CaseDetail {
  transactionId: string;
  amount: number;
  fee: number;
  createdAt: string;
  evidence: Evidence;
  history: PastTransfer[];
  /** Missing until the case is labelled. */
  reveal?: Reveal;
}

export interface SideCounts { name?: string; hits: number; falseAlarms: number; missesSeen: number; alerts: number; precision?: number }
export interface Cell { rules: Level; model: Level; count: number }
export interface ComparisonView { models: string[]; model?: string; labelled: number; rules: SideCounts; ml: SideCounts; matrix: Cell[] }

export interface StuckItem {
  transactionId: string;
  type: 'TRANSFER' | 'DEPOSIT';
  amount: number;
  createdAt: string;
  stuckSince: string;
  attempts: number;
  reason?: string;
  /** Missing for transfers. */
  bankCharged?: boolean;
  retries: number;
  lastRetryAt?: string;
}
export interface Outcome { status: string; failureReason?: string }
export interface Summary { openCases: number; labelledCases: number; stuck: number }
export interface Integrity {
  totalDebit: number;
  totalCredit: number;
  walletsOutOfBalance: number;
  unbalancedTransactions: number;
  ok: boolean;
  checkedAt: string;
}
