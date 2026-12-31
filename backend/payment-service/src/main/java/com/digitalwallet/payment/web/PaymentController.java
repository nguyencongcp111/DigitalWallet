package com.digitalwallet.payment.web;

import com.digitalwallet.payment.client.BpsClient;
import com.digitalwallet.payment.domain.TransactionType;
import com.digitalwallet.payment.service.BankAccountService;
import com.digitalwallet.payment.service.HistoryService;
import com.digitalwallet.payment.service.PaymentFlowService;
import com.digitalwallet.payment.service.TransactionView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** X-Account-Id is injected by the API Gateway after JWT verification. */
@RestController
@RequestMapping("/api")
public class PaymentController {
    public record TransferRequest(
            @NotBlank @Pattern(regexp = "^\\d{10}$", message = "Số ví gồm 10 chữ số") String receiverWalletNumber,
            @NotNull @Positive BigDecimal amount,
            @Size(max = 140, message = "Nội dung tối đa 140 ký tự") String description) {}
    public record DepositRequest(@NotNull UUID linkedBankAccountId, @NotNull @Positive BigDecimal amount,
                                 @Size(max = 140) String description) {}
    public record OtpRequest(@NotBlank @Pattern(regexp = "^\\d{6}$", message = "OTP gồm 6 chữ số") String otp) {}
    /** Step-up by password (audit BH-07); {@code confirmed=false} cancels. Only PASSWORD is accepted (BH-15). */
    public record StepUpRequest(
            @NotBlank @Pattern(regexp = "^PASSWORD$", message = "Phương thức xác thực không được hỗ trợ") String method,
            @Size(max = 72) String password, Boolean confirmed) {
        boolean isConfirmed() { return confirmed == null || confirmed; }
    }
    public record LinkRequest(@NotBlank String bankCode,
                              @NotBlank @Pattern(regexp = "^\\d{6,20}$", message = "Số tài khoản gồm 6-20 chữ số") String accountNumber) {}

    private static final String IDEMPOTENCY_PATTERN = "^[A-Za-z0-9-]{8,100}$";

    private final PaymentFlowService flow;
    private final HistoryService history;
    private final BankAccountService bankAccounts;

    public PaymentController(PaymentFlowService flow, HistoryService history, BankAccountService bankAccounts) {
        this.flow = flow;
        this.history = history;
        this.bankAccounts = bankAccounts;
    }

    // ---- UC01 transfer
    @GetMapping("/transfers/recipient")
    public PaymentFlowService.RecipientInfo recipient(@RequestHeader("X-Account-Id") UUID me,
                                                      @RequestParam String walletNumber) {
        return flow.lookupRecipient(me, walletNumber.trim());
    }

    @PostMapping("/transfers")
    @ResponseStatus(HttpStatus.CREATED)
    public TransactionView transfer(@RequestHeader("X-Account-Id") UUID me,
                                    @RequestHeader("Idempotency-Key") String key,
                                    @Valid @RequestBody TransferRequest r) {
        requireKey(key);
        return flow.createTransfer(me, r.receiverWalletNumber(), r.amount(), r.description(), key);
    }

    // ---- UC07 deposit
    @PostMapping("/deposits")
    @ResponseStatus(HttpStatus.CREATED)
    public TransactionView deposit(@RequestHeader("X-Account-Id") UUID me,
                                   @RequestHeader("Idempotency-Key") String key,
                                   @Valid @RequestBody DepositRequest r) {
        requireKey(key);
        return flow.createDeposit(me, r.linkedBankAccountId(), r.amount(), r.description(), key);
    }

    // ---- UC02 OTP + step-up
    @PostMapping("/transactions/{id}/otp/verify")
    public TransactionView verifyOtp(@RequestHeader("X-Account-Id") UUID me, @PathVariable UUID id,
                                     @Valid @RequestBody OtpRequest r) {
        return flow.verifyOtp(me, id, r.otp());
    }

    @PostMapping("/transactions/{id}/otp/resend")
    public TransactionView resendOtp(@RequestHeader("X-Account-Id") UUID me, @PathVariable UUID id,
                                     @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        if (key != null) requireKey(key);
        return flow.resendOtp(me, id, key);
    }

    @PostMapping("/transactions/{id}/step-up")
    public TransactionView stepUp(@RequestHeader("X-Account-Id") UUID me, @PathVariable UUID id,
                                  @Valid @RequestBody StepUpRequest r,
                                  @RequestHeader(value = "X-Client-IP", required = false) String clientIp) {
        if (r.isConfirmed() && (r.password() == null || r.password().isBlank())) {
            throw new com.digitalwallet.payment.common.ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                    "password: Vui lòng nhập mật khẩu");
        }
        return flow.stepUp(me, id, r.password(), r.isConfirmed(), clientIp);
    }

    @PostMapping("/transactions/{id}/cancel")
    public TransactionView cancel(@RequestHeader("X-Account-Id") UUID me, @PathVariable UUID id) {
        return flow.cancel(me, id);
    }

    // ---- UC04 / UC05 history
    @GetMapping("/transactions")
    public HistoryService.PageView list(@RequestHeader("X-Account-Id") UUID me,
                                        @RequestParam(defaultValue = "0") int page,
                                        @RequestParam(defaultValue = "20") int size,
                                        @RequestParam(required = false) TransactionType type) {
        return history.history(me, type, page, size);
    }

    @GetMapping("/transactions/summary")
    public List<HistoryService.MonthTotal> summary(@RequestHeader("X-Account-Id") UUID me,
                                                   @RequestParam(defaultValue = "6") int months) {
        return history.summary(me, months);
    }

    @GetMapping("/transactions/{id}")
    public TransactionView detail(@RequestHeader("X-Account-Id") UUID me, @PathVariable UUID id) {
        return history.detail(me, id);
    }

    // ---- UC08 / UC09 linked bank accounts
    @GetMapping("/banks")
    public List<BpsClient.Bank> banks() {
        return bankAccounts.banks();
    }

    @GetMapping("/bank-accounts")
    public List<BankAccountService.LinkedBankAccountView> bankAccounts(@RequestHeader("X-Account-Id") UUID me) {
        return bankAccounts.list(me);
    }

    @PostMapping("/bank-accounts")
    @ResponseStatus(HttpStatus.CREATED)
    public BankAccountService.LinkedBankAccountView link(@RequestHeader("X-Account-Id") UUID me,
                                                         @Valid @RequestBody LinkRequest r) {
        return bankAccounts.link(me, r.bankCode(), r.accountNumber());
    }

    @DeleteMapping("/bank-accounts/{id}")
    public Map<String, String> unlink(@RequestHeader("X-Account-Id") UUID me, @PathVariable UUID id) {
        bankAccounts.unlink(me, id);
        return Map.of("message", "Đã hủy liên kết tài khoản ngân hàng");
    }

    @PostMapping("/bank-accounts/{id}/default")
    public BankAccountService.LinkedBankAccountView makeDefault(@RequestHeader("X-Account-Id") UUID me,
                                                                @PathVariable UUID id) {
        return bankAccounts.makeDefault(me, id);
    }

    private static void requireKey(String key) {
        if (key == null || !key.matches(IDEMPOTENCY_PATTERN)) {
            throw new com.digitalwallet.payment.common.ApiException(HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_REQUIRED",
                    "Thiếu hoặc sai định dạng header Idempotency-Key");
        }
    }
}
