package com.digitalwallet.wallet.repository;

import com.digitalwallet.wallet.domain.LedgerPosting;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LedgerPostingRepository extends JpaRepository<LedgerPosting, UUID> {}
