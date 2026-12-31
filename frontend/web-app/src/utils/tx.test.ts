import assert from 'node:assert/strict';
import { test } from 'node:test';
import type { Transaction } from '../types';
import {
  accountLabel, amountError, amountSize, canRepeat, clock, counterparty, groupByMonth, initial, mergePages, monthKey, needFirst, personName, recentRecipients,
  repeatOf, stages,
  waitsForYou, walletLabel, when,
} from './tx.ts';

let n = 0;
const tx = (over: Partial<Transaction> = {}): Transaction => ({
  transactionId: `t${++n}`, type: 'TRANSFER', direction: 'OUT', status: 'COMPLETED', amount: 1000, fee: 0, totalAmount: 1000,
  receiver: { name: 'TRẦN THỊ BÌNH', walletNumber: '2222222222' }, sender: { name: 'LÊ ĐỨC MINH', walletNumber: '1111111111' },
  createdAt: '2026-12-15T05:00:00Z', ...over,
});
const deposit = (over: Partial<Transaction> = {}) => tx({
  type: 'DEPOSIT', direction: 'IN', bankAccount: {
    linkedBankAccountId: 'b', bankCode: 'TCB', bankName: 'Techcombank (mô phỏng)', maskedAccountNumber: '••••6789', accountHolderName: 'A',
  }, ...over,
});

test('a month is the Vietnamese month, whatever the device says', () => {
  assert.equal(monthKey('2026-11-30T17:30:00Z'), '2026-12');   // 00:30 on 1 December
  assert.equal(monthKey('2026-11-30T16:30:00Z'), '2026-11');   // 23:30 on 30 November
  const [a, b] = [tx({ createdAt: '2026-11-30T17:30:00Z' }), tx({ createdAt: '2026-11-30T16:30:00Z' })];
  assert.deepEqual(groupByMonth([a, b]), [{ month: '2026-12', items: [a] }, { month: '2026-11', items: [b] }]);
});

test('a row that slid to the next page is not shown twice', () => {
  const [a, b, c] = [tx(), tx(), tx()];
  assert.deepEqual(mergePages([a, b], [b, c]), [a, b, c]);
});

test('recent recipients: completed transfers I sent, each wallet once, latest first, six at most', () => {
  const to = (w: string, over: Partial<Transaction> = {}) => tx({ receiver: { name: `NGƯỜI ${w}`, walletNumber: w }, ...over });
  assert.deepEqual(recentRecipients([
    to('1'), to('2', { status: 'FAILED' }), to('1'), to('3', { direction: 'IN' }), deposit(), to('4'),
  ]), [{ walletNumber: '1', name: 'Người 1' }, { walletNumber: '4', name: 'Người 4' }]);
  assert.equal(recentRecipients(['1', '2', '3', '4', '5', '6', '7'].map((w) => to(w))).length, 6);
});

test('only OTP and password wait for the user', () => {
  assert.deepEqual((['PENDING_OTP', 'PENDING_STEP_UP', 'PROCESSING', 'COMPLETED', 'NEEDS_REVIEW'] as const)
    .map((status) => waitsForYou(tx({ status }))), [true, true, false, false, false]);
});

test('amount limits, and an unknown balance is left to the server', () => {
  assert.equal(amountError('TRANSFER', 0), null);
  assert.equal(amountError('TRANSFER', 999), 'Số tiền tối thiểu là 1.000 ₫');
  assert.equal(amountError('TRANSFER', 1000, 1000), null);
  assert.equal(amountError('TRANSFER', 50_000_000, 60_000_000), null);
  assert.equal(amountError('TRANSFER', 50_000_001, 60_000_000), 'Số tiền tối đa là 50.000.000 ₫');
  assert.equal(amountError('TRANSFER', 2000, 1000), 'Số dư không đủ');
  assert.equal(amountError('TRANSFER', 2000, undefined), null);
  assert.equal(amountError('DEPOSIT', 9999), 'Số tiền tối thiểu là 10.000 ₫');
  assert.equal(amountError('DEPOSIT', 100_000_000), null);
  assert.equal(amountError('DEPOSIT', 100_000_001), 'Số tiền tối đa là 100.000.000 ₫');
});

test('stages say only what the system knows', () => {
  const show = (t: Transaction) => stages(t).map((s) => `${s.text}: ${s.state}`);
  assert.deepEqual(show(tx()), ['Đã xác thực: done', 'Người nhận đã nhận tiền: done']);
  assert.deepEqual(show(tx({ direction: 'IN' })), ['Tiền đã vào ví: done']);
  assert.deepEqual(show(tx({ status: 'PROCESSING' })), ['Đã xác thực: done', 'Đang chuyển tiền: now']);
  assert.deepEqual(show(tx({ status: 'OTP_VERIFIED' })), ['Đã xác thực: done', 'Đang chuyển tiền: now']);
  assert.deepEqual(show(deposit()), ['Ngân hàng đã chuyển tiền: done', 'Tiền đã vào ví: done']);
  assert.deepEqual(show(deposit({ status: 'PROCESSING' })), ['Đang chờ ngân hàng xác nhận: now']);
  assert.deepEqual(show(deposit({ status: 'PROCESSING', bankReference: 'BPS-1' })),
    ['Ngân hàng đã chuyển tiền: done', 'Đang cộng tiền vào ví: now']);
  for (const status of ['NEEDS_REVIEW', 'FAILED', 'EXPIRED', 'CANCELLED', 'PENDING_OTP', 'PENDING_STEP_UP'] as const) {
    assert.deepEqual(stages(tx({ status })), []);
  }
});

test('a transfer can be repeated only when its money is no longer moving', () => {
  for (const status of ['COMPLETED', 'FAILED', 'EXPIRED', 'CANCELLED'] as const) assert.equal(canRepeat(tx({ status })), true);
  for (const status of ['PROCESSING', 'OTP_VERIFIED', 'NEEDS_REVIEW', 'PENDING_OTP', 'PENDING_STEP_UP'] as const) {
    assert.equal(canRepeat(tx({ status })), false);
  }
  assert.equal(canRepeat(tx({ direction: 'IN' })), false);
  assert.equal(canRepeat(deposit()), false);
});

test('what a new wallet has to do first', () => {
  assert.equal(needFirst('DEPOSIT', 0, 0), 'BANK');
  assert.equal(needFirst('DEPOSIT', 1, 0), null);
  assert.equal(needFirst('TRANSFER', 0, 0), 'BANK');
  assert.equal(needFirst('TRANSFER', 1, 0), 'DEPOSIT');
  assert.equal(needFirst('TRANSFER', 0, 50_000), null);          // money can also arrive from another person
  assert.equal(needFirst('TRANSFER', 0, undefined), null);       // balance unknown: never block
  assert.equal(needFirst('TRANSFER', undefined, 0), 'DEPOSIT');  // the deposit page asks for the bank itself
  assert.equal(needFirst('DEPOSIT', undefined, 0), null);
});

test('names stored in capitals are readable in lists', () => {
  assert.equal(personName('NGUYỄN THỊ ÁNH ĐÀO'), 'Nguyễn Thị Ánh Đào');
  assert.equal(personName('Mary McDonald'), 'Mary McDonald');
  assert.equal(personName(undefined), 'Không rõ tên');
  assert.equal(walletLabel('9704118265'), '9704 118 265');
  assert.equal(accountLabel('********1001'), '•••• 1001');
  assert.equal(counterparty(tx()), 'Trần Thị Bình');
  assert.equal(counterparty(tx({ direction: 'IN' })), 'Lê Đức Minh');
  assert.equal(counterparty(deposit()), 'Nạp từ Techcombank');
  assert.equal(counterparty(deposit({ bankAccount: undefined })), 'Nạp từ ngân hàng');
});

test('long amounts step down instead of wrapping', () => {
  assert.deepEqual(['0 ₫', '32.500.000 ₫', '285.000.000 ₫', '1.250.000.000 ₫', '12.500.000.000 ₫', '999.999.999.999 ₫'].map(amountSize),
    ['full', 'full', 'm', 'l', 'xl', 'xl']);
});

test('times are short and Vietnamese', () => {
  const now = Date.parse('2026-12-31T10:00:00Z');
  assert.equal(when('2026-12-31T07:20:00Z', now), 'Hôm nay, 14:20');
  assert.equal(when('2026-12-30T17:05:00Z', now), 'Hôm nay, 00:05');
  assert.equal(when('2026-12-30T12:42:00Z', now), 'Hôm qua, 19:42');
  assert.equal(when('2026-12-29T05:08:00Z', now), '29/12, 12:08');
  assert.equal(when('2025-12-29T05:08:00Z', now), '29/12/2025, 12:08');
});

test('the clock is Vietnamese, and a person is drawn by the given name', () => {
  assert.equal(clock('2026-12-31T17:05:00Z'), '00:05');
  assert.equal(initial(' Lê Đức  Ánh '), 'Á');
  assert.equal(initial(''), '');
});

test('sending again carries recipient, amount and message, nothing else', () => {
  assert.deepEqual(repeatOf(tx({ amount: 250000, description: 'Tiền điện' })), { repeat: { walletNumber: '2222222222', amount: 250000, description: 'Tiền điện' } });
});
