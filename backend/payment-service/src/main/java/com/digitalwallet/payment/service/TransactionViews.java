package com.digitalwallet.payment.service;

import com.digitalwallet.payment.domain.LinkedBankAccount;
import com.digitalwallet.payment.domain.LinkedBankAccountRepository;
import com.digitalwallet.payment.domain.Transaction;
import com.digitalwallet.payment.domain.TransactionType;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class TransactionViews {
    private final LinkedBankAccountRepository banks;

    public TransactionViews(LinkedBankAccountRepository banks) {
        this.banks = banks;
    }

    /** View from the perspective of {@code viewer}; risk details are only shown to the initiator. */
    public TransactionView of(Transaction t, UUID viewer) {
        boolean initiator = t.getInitiatorAccountId().equals(viewer);
        String direction = (initiator && t.getType() == TransactionType.TRANSFER) ? "OUT" : "IN";

        TransactionView.BankInfo bank = null;
        if (t.getLinkedBankAccountId() != null) {
            LinkedBankAccount b = banks.findById(t.getLinkedBankAccountId()).orElse(null);
            if (b != null) {
                bank = new TransactionView.BankInfo(b.getId(), b.getBankCode(), b.getBankName(), b.maskedNumber(),
                        b.getAccountHolderName());
            }
        }
        TransactionView.Party sender = t.getType() == TransactionType.TRANSFER
                ? new TransactionView.Party(t.getSenderName(), t.getSenderWalletNumber())
                : new TransactionView.Party(t.getSenderName(), null);
        TransactionView.Party receiver = new TransactionView.Party(t.getReceiverName(), t.getReceiverWalletNumber());

        TransactionView.Risk risk = null;
        if (initiator && t.getEvaluationStatus() != null) {
            List<String> reasons = t.getRiskReasons() == null || t.getRiskReasons().isBlank()
                    ? List.of() : Arrays.asList(t.getRiskReasons().split(","));
            risk = new TransactionView.Risk(t.getEvaluationStatus(), t.getRiskLevel(), t.getRiskScore(), reasons,
                    t.getRiskModel());
        }
        return new TransactionView(t.getId(), t.getType().name(), direction, t.getStatus().name(), t.getAmount(),
                t.getFee(), initiator ? t.getAmount().add(t.getFee()) : t.getAmount(), t.getDescription(),
                sender, receiver, bank, risk, initiator ? t.isStepUpRequired() : null,
                initiator ? t.getStepUpMethod() : null,
                initiator ? t.getFailureCode() : null, initiator ? t.getFailureReason() : null,
                t.getBankReference(), t.getCreatedAt(), t.getCompletedAt(), null);
    }
}
