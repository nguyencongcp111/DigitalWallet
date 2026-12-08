package com.digitalwallet.payment.service;

import com.digitalwallet.payment.client.AuthClient;
import com.digitalwallet.payment.client.BpsClient;
import com.digitalwallet.payment.common.ApiException;
import com.digitalwallet.payment.config.PaymentProperties;
import com.digitalwallet.payment.domain.LinkedBankAccount;
import com.digitalwallet.payment.domain.LinkedBankAccountRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** UC08 (list) and UC09 (link via BPS confirmation). */
@Service
public class BankAccountService {
    public record LinkedBankAccountView(UUID linkedBankAccountId, String bankCode, String bankName,
                                        String accountNumber, String maskedAccountNumber, String accountHolderName,
                                        String status, boolean isDefault, Instant linkedAt) {
        static LinkedBankAccountView of(LinkedBankAccount b) {
            return new LinkedBankAccountView(b.getId(), b.getBankCode(), b.getBankName(), b.getAccountNumber(),
                    b.maskedNumber(), b.getAccountHolderName(), b.getStatus().name(), b.isDefault(), b.getLinkedAt());
        }
    }

    private final LinkedBankAccountRepository repo;
    private final BpsClient bps;
    private final AuthClient auth;
    private final PaymentProperties props;

    public BankAccountService(LinkedBankAccountRepository repo, BpsClient bps, AuthClient auth, PaymentProperties props) {
        this.repo = repo;
        this.bps = bps;
        this.auth = auth;
        this.props = props;
    }

    public List<BpsClient.Bank> banks() {
        return PaymentFlowService.remote(bps::banks);
    }

    @Transactional(readOnly = true)
    public List<LinkedBankAccountView> list(UUID accountId) {
        return repo.findByAccountIdAndStatusOrderByLinkedAtAsc(accountId, LinkedBankAccount.Status.ACTIVE)
                .stream().map(LinkedBankAccountView::of).toList();
    }

    public LinkedBankAccountView link(UUID accountId, String bankCode, String accountNumber) {
        String code = bankCode.trim().toUpperCase();
        String number = accountNumber.trim();
        repo.findByBankCodeAndAccountNumberAndStatus(code, number, LinkedBankAccount.Status.ACTIVE).ifPresent(b -> {
            throw new ApiException(HttpStatus.CONFLICT, "ACCOUNT_ALREADY_LINKED",
                    b.getAccountId().equals(accountId)
                            ? "Tài khoản ngân hàng này đã được liên kết với ví của bạn"
                            : "Tài khoản ngân hàng này đã được liên kết với một ví khác");
        });
        long count = repo.countByAccountIdAndStatus(accountId, LinkedBankAccount.Status.ACTIVE);
        if (count >= props.limits().maxLinkedBankAccounts()) {
            throw ApiException.business("LINK_LIMIT_REACHED",
                    "Chỉ được liên kết tối đa " + props.limits().maxLinkedBankAccounts() + " tài khoản ngân hàng");
        }
        String holder = PaymentFlowService.remote(() -> auth.account(accountId)).fullName();

        // The simulated bank confirms the link request.
        BpsClient.LinkResponse r = PaymentFlowService.remote(() -> bps.requestLink(code, number, holder));
        if (!"APPROVED".equals(r.status())) {
            String code2 = "NOT_FOUND".equals(r.status()) ? "BANK_ACCOUNT_NOT_FOUND" : "BANK_LINK_REJECTED";
            throw ApiException.business(code2, r.reason() == null ? "Ngân hàng từ chối liên kết" : r.reason());
        }
        try {
            LinkedBankAccount saved = repo.saveAndFlush(new LinkedBankAccount(accountId, code, r.bankName(), number,
                    r.accountHolderName(), count == 0, r.linkReference()));
            return LinkedBankAccountView.of(saved);
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(HttpStatus.CONFLICT, "ACCOUNT_ALREADY_LINKED",
                    "Tài khoản ngân hàng này đã được liên kết với một ví khác");
        }
    }

    @Transactional
    public void unlink(UUID accountId, UUID id) {
        LinkedBankAccount b = owned(accountId, id);
        boolean wasDefault = b.isDefault();
        b.unlink();
        if (wasDefault) {
            repo.findByAccountIdAndStatusOrderByLinkedAtAsc(accountId, LinkedBankAccount.Status.ACTIVE).stream()
                    .filter(o -> !o.getId().equals(id)).findFirst().ifPresent(o -> o.setDefault(true));
        }
    }

    @Transactional
    public LinkedBankAccountView makeDefault(UUID accountId, UUID id) {
        LinkedBankAccount target = owned(accountId, id);
        repo.findByAccountIdAndStatusOrderByLinkedAtAsc(accountId, LinkedBankAccount.Status.ACTIVE)
                .forEach(b -> b.setDefault(b.getId().equals(id)));
        return LinkedBankAccountView.of(target);
    }

    private LinkedBankAccount owned(UUID accountId, UUID id) {
        return repo.findById(id).filter(b -> b.getAccountId().equals(accountId) && b.isActive())
                .orElseThrow(() -> ApiException.notFound("BANK_ACCOUNT_NOT_FOUND", "Không tìm thấy tài khoản liên kết"));
    }
}
