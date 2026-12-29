export interface Account {
  accountId: string;
  username: string;
  fullName: string;
  dob?: string;
  email: string;
  phoneNumber?: string;
  accountStatus: 'ACTIVE' | 'INACTIVE' | 'LOCKED';
  emailVerified: boolean;
  createdAt: string;
  role: 'USER' | 'ADMIN';
}

export interface TokenResponse {
  accessToken: string;
  tokenType: string;
  expiresIn: number;
  account: Account;
}

export interface Wallet {
  walletId: string;
  accountId: string;
  walletNumber: string;
  balance: number;
  status: 'ACTIVE' | 'LOCKED' | 'CLOSED';
  createdAt: string;
}

export type TxStatus =
  | 'PENDING_OTP'
  | 'OTP_VERIFIED'
  | 'PENDING_STEP_UP'
  | 'PROCESSING'
  | 'COMPLETED'
  | 'FAILED'
  | 'CANCELLED'
  | 'EXPIRED'
  | 'NEEDS_REVIEW';

export interface Transaction {
  transactionId: string;
  type: 'TRANSFER' | 'DEPOSIT';
  direction: 'IN' | 'OUT';
  status: TxStatus;
  amount: number;
  fee: number;
  totalAmount: number;
  description?: string;
  sender?: { name?: string; walletNumber?: string };
  receiver?: { name?: string; walletNumber?: string };
  bankAccount?: {
    linkedBankAccountId: string;
    bankCode: string;
    bankName: string;
    maskedAccountNumber: string;
    accountHolderName: string;
  };
  risk?: {
    evaluationStatus: 'EVALUATED' | 'NOT_EVALUATED';
    riskLevel?: 'LOW' | 'MEDIUM' | 'HIGH';
    riskScore?: number;
    reasons: string[];
    model?: string;
  };
  stepUpRequired?: boolean;
  stepUpMethod?: string;
  failureCode?: string;
  failureReason?: string;
  bankReference?: string;
  createdAt: string;
  completedAt?: string;
  otp?: { sentTo: string; expiresAt: string; resendAfterSeconds: number };
}

export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
}

export interface Bank {
  bankCode: string;
  bankName: string;
}

export interface LinkedBankAccount {
  linkedBankAccountId: string;
  bankCode: string;
  bankName: string;
  accountNumber: string;
  maskedAccountNumber: string;
  accountHolderName: string;
  status: 'ACTIVE' | 'UNLINKED';
  isDefault: boolean;
  linkedAt: string;
}

export interface OtpIssued {
  otpId: string;
  sentTo: string;
  expiresAt: string;
  resendAfterSeconds: number;
}

/** Current email OTP state (countdown after a reload). */
export interface OtpStatus {
  exists: boolean;
  sentTo?: string | null;
  expiresAt?: string | null;
  resendAfterSeconds: number;
  remainingAttempts: number;
  lockedUntil?: string | null;
}

/** UC10 response. */
export interface ProfileUpdate {
  account: Account;
  emailChanged: boolean;
  emailOtp?: OtpIssued | null;
  /** New token when the email changed (older tokens are revoked). */
  accessToken?: string | null;
}

export interface AppNotification {
  notificationId: string;
  type: string;
  title: string;
  message: string;
  action?: 'VERIFY_EMAIL' | null;
  read: boolean;
  createdAt: string;
}

export interface NotificationList {
  items: AppNotification[];
  unreadCount: number;
}

export interface Recipient {
  walletNumber: string;
  fullName: string;
  self: boolean;
}
