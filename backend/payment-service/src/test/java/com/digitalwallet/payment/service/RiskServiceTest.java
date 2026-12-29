package com.digitalwallet.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.digitalwallet.payment.client.AuthClient;
import com.digitalwallet.payment.client.FdsClient;
import com.digitalwallet.payment.client.WalletClient;
import com.digitalwallet.payment.config.PaymentProperties;
import com.digitalwallet.payment.domain.Transaction;
import com.digitalwallet.payment.domain.TransactionRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class RiskServiceTest {
    private final FdsClient fds = mock(FdsClient.class);
    private final RiskEvaluationRecorder recorder = mock(RiskEvaluationRecorder.class);
    private final Transaction tx = Transaction.transfer(UUID.randomUUID(), UUID.randomUUID(), "1111111111", "A",
            UUID.randomUUID(), "2222222222", "B", new BigDecimal("100000"), BigDecimal.ZERO, null, "key");
    private final TransactionRepository txs = mock(TransactionRepository.class);
    private final AuthClient auth = mock(AuthClient.class);
    private RiskService risk;

    @BeforeEach
    void setUp() {
        when(txs.sumTransfers(any(), any(), any())).thenReturn(BigDecimal.ZERO);
        when(auth.account(any())).thenReturn(new AuthClient.AccountInfo(tx.getInitiatorAccountId(), "A", "a@example.test",
                "ACTIVE", true, Instant.now().minusSeconds(86_400 * 30)));
        WalletClient wallets = mock(WalletClient.class);
        when(wallets.byId(any())).thenReturn(new WalletClient.WalletInfo(UUID.randomUUID(), UUID.randomUUID(), "1111111111",
                new BigDecimal("5000000"), "ACTIVE"));
        PaymentProperties props = mock(PaymentProperties.class);
        when(props.zone()).thenReturn(ZoneId.of("Asia/Ho_Chi_Minh"));
        when(props.fds()).thenReturn(new PaymentProperties.Fds(2000, new BigDecimal("10000000"), new BigDecimal("5000000"),
                5, new BigDecimal("0.40"), new BigDecimal("0.70"), new BigDecimal("1000000")));
        risk = new RiskService(fds, txs, auth, wallets, props, recorder);
    }

    private static FdsClient.EvaluationResponse low(FdsClient.Shadow shadow) {
        return new FdsClient.EvaluationResponse(UUID.randomUUID(), "EVALUATED", new BigDecimal("0.1"), "LOW", "rules", "1",
                List.of(), shadow);
    }

    @Test
    void shadowNeverChangesTheDecision() {
        var shadow = new FdsClient.Shadow(new BigDecimal("0.99"), "HIGH", "wallet-rf", "1.0.0", List.of("ML_AMOUNT"));
        when(fds.evaluate(any())).thenReturn(low(shadow));
        RiskAssessment a = risk.assess(tx);
        assertThat(a.stepUpRequired()).isFalse();
        assertThat(a.riskLevel()).isEqualTo("LOW");
        assertThat(a.reasons()).isEmpty();
        verify(recorder).record(any(), eq(a), eq(shadow));
    }

    @Test
    void recordsFallbackWhenFdsIsDown() {
        when(fds.evaluate(any())).thenThrow(new IllegalStateException("down"));
        risk.assess(tx);
        var decision = ArgumentCaptor.forClass(RiskAssessment.class);
        verify(recorder).record(any(), decision.capture(), isNull());
        assertThat(decision.getValue().evaluationStatus()).isEqualTo("NOT_EVALUATED");
    }

    @Test
    void recorderFailureDoesNotAffectAssessment() {
        when(fds.evaluate(any())).thenReturn(low(null));
        doThrow(new IllegalStateException("db")).when(recorder).record(any(), any(), any());
        assertThat(risk.assess(tx).riskLevel()).isEqualTo("LOW");
    }

    @Test
    void anUnknownAccountAgeIsScoredAsBeforeButMarked() {
        when(fds.evaluate(any())).thenReturn(low(null));
        risk.assess(tx);
        when(auth.account(any())).thenThrow(new IllegalStateException("Auth is down"));
        risk.assess(tx);
        var sent = ArgumentCaptor.forClass(FdsClient.EvaluationRequest.class);
        verify(fds, times(2)).evaluate(sent.capture());
        assertThat(sent.getAllValues()).extracting(FdsClient.EvaluationRequest::accountAgeDays).containsExactly(30, 0);
        assertThat(sent.getAllValues()).extracting(FdsClient.EvaluationRequest::accountAgeKnown).containsExactly(true, false);
    }

    @Test
    void modelOnlyFeaturesNeverBlockThePayment() {
        when(txs.averageCompletedTransfer(any(), any())).thenThrow(new IllegalStateException("query failed"));
        when(fds.evaluate(any())).thenReturn(low(null));
        assertThat(risk.assess(tx).evaluationStatus()).isEqualTo("EVALUATED");
        var sent = ArgumentCaptor.forClass(FdsClient.EvaluationRequest.class);
        verify(fds).evaluate(sent.capture());
        assertThat(sent.getValue().amountToAvg30d()).isNull();
        assertThat(sent.getValue().distinctRecipients24h()).isNull();
        assertThat(sent.getValue().senderBalance()).isEqualByComparingTo("5000000");
    }
}
