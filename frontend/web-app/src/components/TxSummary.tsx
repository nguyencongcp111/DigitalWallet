import type { Transaction } from '../types';
import { RISK_REASON_LABEL, dateTime, money } from '../utils/format';
import { Row, StatusBadge } from './ui';

export function TxSummary({ tx, showRisk = true }: { tx: Transaction; showRisk?: boolean }) {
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
      {showRisk && tx.risk && (
        <Row label="Đánh giá rủi ro (FDS)">
          {tx.risk.evaluationStatus === 'EVALUATED' ? (
            <span className={`risk risk-${tx.risk.riskLevel?.toLowerCase()}`}>
              {tx.risk.riskLevel} · điểm {Number(tx.risk.riskScore ?? 0).toFixed(2)}
            </span>
          ) : (
            <span className="risk risk-na">Chưa đánh giá được (dự phòng)</span>
          )}
          {tx.risk.reasons.length > 0 && (
            <span className="reasons">{tx.risk.reasons.map((r) => RISK_REASON_LABEL[r] ?? r).join(' · ')}</span>
          )}
          {tx.stepUpMethod && <span className="reasons">Đã xác thực bổ sung: khuôn mặt (mô phỏng)</span>}
        </Row>
      )}
    </div>
  );
}
