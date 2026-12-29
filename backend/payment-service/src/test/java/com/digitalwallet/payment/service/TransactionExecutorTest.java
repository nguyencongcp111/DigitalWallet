package com.digitalwallet.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.digitalwallet.payment.client.BpsClient;
import com.digitalwallet.payment.client.WalletClient;
import com.digitalwallet.payment.config.PaymentProperties;
import com.digitalwallet.payment.domain.LinkedBankAccount;
import com.digitalwallet.payment.domain.LinkedBankAccountRepository;
import com.digitalwallet.payment.domain.Transaction;
import com.digitalwallet.payment.domain.TransactionStatus;
import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * A deposit whose bank reply was lost, and whose bank account was unlinked before the next attempt: the missing
 * reference means "unknown", so the bank is asked and never charged. The bank is a real HTTP server.
 */
class TransactionExecutorTest {
    private static final BigDecimal AMOUNT = new BigDecimal("5000000");

    private final List<String> bankCalls = new ArrayList<>();
    private final WalletClient wallets = mock(WalletClient.class);
    private final TxStore store = mock(TxStore.class);
    private final LinkedBankAccountRepository banks = mock(LinkedBankAccountRepository.class);
    private HttpServer bankServer;
    private int bankStatus;
    private String bankBody;
    private Transaction tx;

    @BeforeEach
    void unlinkedDeposit() throws Exception {
        bankServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        bankServer.createContext("/", exchange -> {
            bankCalls.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            byte[] body = bankBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(bankStatus, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        bankServer.start();

        LinkedBankAccount bank = mock(LinkedBankAccount.class);
        UUID bankId = UUID.randomUUID();
        when(bank.getId()).thenReturn(bankId);
        when(bank.isActive()).thenReturn(false);
        when(banks.findById(bankId)).thenReturn(Optional.of(bank));
        tx = Transaction.deposit(UUID.randomUUID(), bank, UUID.randomUUID(), "1111111111", "A", AMOUNT, null, "key");
        ReflectionTestUtils.setField(tx, "status", TransactionStatus.PROCESSING);
        when(store.get(tx.getId())).thenReturn(tx);
        when(store.withLock(any(), any())).thenAnswer(i -> i.<Function<Transaction, ?>>getArgument(1).apply(tx));
    }

    @AfterEach
    void stopBank() { bankServer.stop(0); }

    private void execute(int status, String body) {
        bankStatus = status;
        bankBody = body;
        String url = "http://127.0.0.1:" + bankServer.getAddress().getPort();
        BpsClient bps = new BpsClient(new PaymentProperties(null, null, new PaymentProperties.Services(null, null, null, url, null,
                "test-token-0123456789-0123456789-0123456789"), null, 15, null));
        new TransactionExecutor(store, wallets, bps, banks).execute(tx.getId());
        assertThat(bankCalls).containsExactly("GET /api/v1/payments/" + tx.getId());
    }

    private String payment(String status, String reference) {
        return "{\"paymentRequestId\":\"" + tx.getId() + "\",\"status\":\"" + status + "\",\"reference\":\"" + reference + "\"}";
    }

    @Test
    void chargedBeforeUnlinkingIsCredited() {
        execute(200, payment("SUCCEEDED", "BPS-1"));
        verify(wallets).deposit(tx.getId(), tx.getReceiverWalletId(), AMOUNT);
        assertThat(tx.getStatus()).isEqualTo(TransactionStatus.COMPLETED);
        assertThat(tx.getBankReference()).isEqualTo("BPS-1");
    }

    @Test
    void neverChargedFails() {
        execute(404, "{\"detail\":\"x\",\"code\":\"PAYMENT_NOT_FOUND\",\"message\":\"Không tìm thấy thanh toán\"}");
        verifyNoInteractions(wallets);
        assertThat(tx.getStatus()).isEqualTo(TransactionStatus.FAILED);
        assertThat(tx.getFailureCode()).isEqualTo("BANK_ACCOUNT_UNLINKED");
    }

    @Test
    void alreadyRefundedFails() {
        execute(200, payment("REFUNDED", "BPS-1"));
        verifyNoInteractions(wallets);
        assertThat(tx.getFailureCode()).isEqualTo("DEPOSIT_REVERSED");
    }

    @Test
    void noAnswerFromTheBankStaysUnknown() {
        execute(503, "{}");
        assertThat(tx.getStatus()).isEqualTo(TransactionStatus.PROCESSING);
    }

    @Test
    void anotherRefusalIsNotProofThatNothingWasCharged() {
        execute(401, "{\"code\":\"UNAUTHORIZED\",\"message\":\"x\"}");
        assertThat(tx.getStatus()).isEqualTo(TransactionStatus.PROCESSING);
    }
}
