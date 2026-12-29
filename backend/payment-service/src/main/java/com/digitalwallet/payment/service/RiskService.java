package com.digitalwallet.payment.service;

import com.digitalwallet.payment.client.AuthClient;
import com.digitalwallet.payment.client.FdsClient;
import com.digitalwallet.payment.client.WalletClient;
import com.digitalwallet.payment.config.PaymentProperties;
import com.digitalwallet.payment.domain.Transaction;
import com.digitalwallet.payment.domain.TransactionRepository;
import com.digitalwallet.payment.domain.TransactionStatus;
import com.digitalwallet.payment.domain.TransactionType;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Builds the feature vector from Payment-owned data, calls FDS, applies the policy. */
@Service
public class RiskService {
    private static final Logger log = LoggerFactory.getLogger(RiskService.class);

    private final FdsClient fds;
    private final TransactionRepository txs;
    private final AuthClient auth;
    private final WalletClient wallets;
    private final PaymentProperties props;
    private final RiskEvaluationRecorder recorder;

    public RiskService(FdsClient fds, TransactionRepository txs, AuthClient auth, WalletClient wallets,
                       PaymentProperties props, RiskEvaluationRecorder recorder) {
        this.fds = fds;
        this.txs = txs;
        this.auth = auth;
        this.wallets = wallets;
        this.props = props;
        this.recorder = recorder;
    }

    public RiskAssessment assess(Transaction tx) {
        FdsClient.EvaluationRequest features = features(tx, Instant.now());
        FdsClient.Shadow shadow = null;
        RiskAssessment a;
        try {
            FdsClient.EvaluationResponse answer = fds.evaluate(features);
            a = RiskPolicy.fromFds(answer, props.fds());
            shadow = answer.shadow();
        } catch (RiskPolicy.InvalidFdsResponse e) {
            log.warn("Invalid FDS answer for tx {} -> treated as NOT_EVALUATED: {}", tx.getId(), e.getMessage());
            a = RiskPolicy.fallback(features, props.fds(), "FDS_INVALID_RESPONSE");
        } catch (Exception e) {
            log.warn("FDS unavailable for tx {} -> Conditional Fail-open fallback: {}", tx.getId(), e.getMessage());
            a = RiskPolicy.fallback(features, props.fds());
        }
        RiskAssessment decision = RiskPolicy.applyMissingFeatures(a, features, props.fds());
        try {
            recorder.record(features, decision, shadow);
        } catch (Exception e) {
            log.warn("risk evaluation of tx {} was not recorded: {}", tx.getId(), e.getMessage());   // never blocks a payment
        }
        return decision;
    }

    /** Mirrored offline by fraud-detection-service/experiments/features/wallet.py (see FeatureParityTest). */
    FdsClient.EvaluationRequest features(Transaction tx, Instant now) {
        int txLastHour = (int) txs.countSince(tx.getInitiatorAccountId(), now.minus(Duration.ofHours(1)), tx.getId());
        BigDecimal last24h = txs.sumTransfers(tx.getInitiatorAccountId(),
                List.of(TransactionStatus.COMPLETED, TransactionStatus.PROCESSING), now.minus(Duration.ofHours(24)));
        boolean newRecipient = tx.getType() == TransactionType.TRANSFER
                && !txs.hasCompletedTransfer(tx.getSenderWalletId(), tx.getReceiverWalletId());
        int hour = now.atZone(props.zone()).getHour();

        int ageDays = 0;
        boolean ageKnown = false;
        BigDecimal balance = null;
        try {
            Instant created = auth.account(tx.getInitiatorAccountId()).createdAt();
            ageDays = (int) Duration.between(created, now).toDays();
            ageKnown = true;
        } catch (Exception e) {
            log.debug("account age unavailable: {}", e.getMessage());
        }
        try {
            balance = wallets.byId(tx.getType() == TransactionType.TRANSFER
                    ? tx.getSenderWalletId() : tx.getReceiverWalletId()).balance();
        } catch (Exception e) {
            log.debug("balance unavailable: {}", e.getMessage());
        }
        Double toAverage = null;
        Integer recipients = null;
        Integer senders = null;
        Double sinceDeposit = null;
        if (tx.getType() == TransactionType.TRANSFER) {
            try {
                Double average = txs.averageCompletedTransfer(tx.getInitiatorAccountId(), now.minus(Duration.ofDays(30)));
                toAverage = average == null || average == 0 ? null : tx.getAmount().doubleValue() / average;
                Instant dayAgo = now.minus(Duration.ofHours(24));
                recipients = txs.distinctRecipients(tx.getInitiatorAccountId(), dayAgo);
                senders = txs.distinctSenders(tx.getReceiverWalletId(), dayAgo);
                Instant deposit = txs.lastCompletedDeposit(tx.getInitiatorAccountId());
                sinceDeposit = deposit == null ? null : Math.max(0, Duration.between(deposit, now).toMillis() / 60_000.0);
            } catch (Exception e) {      // the rules do not need these: a failure must not hold up the payment
                log.warn("ML-only features unavailable for tx {}: {}", tx.getId(), e.getMessage());
                toAverage = null;
                recipients = null;
                senders = null;
                sinceDeposit = null;
            }
        }
        return new FdsClient.EvaluationRequest(tx.getId(), tx.getType().name(), tx.getInitiatorAccountId(),
                tx.getAmount(), tx.getFee(), balance, newRecipient, txLastHour, last24h, hour, ageDays,
                toAverage, recipients, senders, sinceDeposit, ageKnown);
    }
}
