import type { Transaction } from '../types';
import { dateTime, money } from '../utils/format';
import { Row, StatusBadge } from './ui';

export function TxSummary({ tx }: { tx: Transaction }) {
  const isTransfer = tx.type === 'TRANSFER';
  return (
    <div className="rows">
      <Row label="Mã giao dịch"><code>{tx.transactionId}</code></Row>
      <Row label="Loại">{isTransfer ? 'Chuyển tiền' : 'Nạp tiền'}</Row>
      <Row label="Trạng thái"><StatusBadge status={tx.status} /></Row>
      {isTransfer ? (
        <>
          <Row label="Người gửi">{tx.sender?.name} · {tx.sender?.walletNumber}</Row>
          <Row label="Người nhận">{tx.receiver?.name} · {tx.receiver?.walletNumber}</Row>
        </>
      ) : (
        <>
          <Row label="Nguồn tiền">
            {tx.bankAccount ? `${tx.bankAccount.bankName} · ${tx.bankAccount.maskedAccountNumber}` : tx.sender?.name}
          </Row>
          <Row label="Ví nhận">{tx.receiver?.name} · {tx.receiver?.walletNumber}</Row>
        </>
      )}
      <Row label="Số tiền"><strong className={tx.direction === 'IN' ? 'amount-in' : 'amount-out'}>
        {tx.direction === 'IN' ? '+' : '−'}{money(tx.amount)}</strong></Row>
      {tx.fee > 0 && <Row label="Phí">{money(tx.fee)}</Row>}
      {tx.description && <Row label="Nội dung">{tx.description}</Row>}
      <Row label="Thời gian tạo">{dateTime(tx.createdAt)}</Row>
      {tx.completedAt && <Row label="Thời gian hoàn tất">{dateTime(tx.completedAt)}</Row>}
      {tx.bankReference && <Row label="Mã tham chiếu ngân hàng"><code>{tx.bankReference}</code></Row>}
      {tx.failureReason && <Row label="Lý do">{tx.failureReason}</Row>}
      {tx.stepUpMethod && <Row label="Xác thực thêm">Đã xác thực thêm bằng mật khẩu</Row>}
    </div>
  );
}
