package com.digitalwallet.payment.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LinkedBankAccountRepository extends JpaRepository<LinkedBankAccount, UUID> {
    List<LinkedBankAccount> findByAccountIdAndStatusOrderByLinkedAtAsc(UUID accountId, LinkedBankAccount.Status status);
    Optional<LinkedBankAccount> findByBankCodeAndAccountNumberAndStatus(String bankCode, String accountNumber,
                                                                        LinkedBankAccount.Status status);
    long countByAccountIdAndStatus(UUID accountId, LinkedBankAccount.Status status);
}
