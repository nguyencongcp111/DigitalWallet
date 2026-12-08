package com.digitalwallet.wallet.repository;

import com.digitalwallet.wallet.domain.LedgerAccount;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LedgerAccountRepository extends JpaRepository<LedgerAccount, UUID> {}
