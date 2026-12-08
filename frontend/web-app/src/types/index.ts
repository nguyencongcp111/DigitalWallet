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
  | 'EXPIRED';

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

export interface Recipient {
  walletNumber: string;
  fullName: string;
  self: boolean;
}
