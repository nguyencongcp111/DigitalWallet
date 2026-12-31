package com.digitalwallet.payment.domain;

import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TransactionRepository extends JpaRepository<Transaction, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Transaction t where t.id = :id")
    Optional<Transaction> lockById(@Param("id") UUID id);

    /** History: everything I started, plus completed money that arrived in my wallet. */
    @Query("""
        select t from Transaction t
        where (t.initiatorAccountId = :accountId
               or (t.receiverWalletId = :walletId and t.status = com.digitalwallet.payment.domain.TransactionStatus.COMPLETED))
          and (:type is null or t.type = :type)
        order by t.createdAt desc""")
    Page<Transaction> history(@Param("accountId") UUID accountId, @Param("walletId") UUID walletId,
                              @Param("type") TransactionType type, Pageable pageable);

    /** Completed money in and out of one person, for the monthly totals; the same ownership rule as {@link #history}. */
    @Query("""
        select t from Transaction t
        where (t.initiatorAccountId = :accountId or t.receiverWalletId = :walletId)
          and t.status = com.digitalwallet.payment.domain.TransactionStatus.COMPLETED and t.createdAt >= :since""")
    List<Transaction> completedSince(@Param("accountId") UUID accountId, @Param("walletId") UUID walletId,
                                     @Param("since") Instant since);

    @Query("""
        select coalesce(sum(t.amount), 0) from Transaction t
        where t.initiatorAccountId = :accountId and t.type = com.digitalwallet.payment.domain.TransactionType.TRANSFER
          and t.status in :statuses and t.createdAt >= :since""")
    BigDecimal sumTransfers(@Param("accountId") UUID accountId, @Param("statuses") Collection<TransactionStatus> statuses,
                            @Param("since") Instant since);

    @Query("select count(t) from Transaction t where t.initiatorAccountId = :accountId and t.createdAt >= :since and t.id <> :excludeId")
    long countSince(@Param("accountId") UUID accountId, @Param("since") Instant since, @Param("excludeId") UUID excludeId);

    @Query("""
        select count(t) > 0 from Transaction t
        where t.senderWalletId = :sender and t.receiverWalletId = :receiver
          and t.status = com.digitalwallet.payment.domain.TransactionStatus.COMPLETED""")
    boolean hasCompletedTransfer(@Param("sender") UUID sender, @Param("receiver") UUID receiver);

    // ML-only features (F1); definitions shared with fraud-detection-service/experiments/features/wallet.py
    @Query("""
        select avg(t.amount) from Transaction t
        where t.initiatorAccountId = :accountId and t.type = com.digitalwallet.payment.domain.TransactionType.TRANSFER
          and t.status = com.digitalwallet.payment.domain.TransactionStatus.COMPLETED and t.createdAt >= :since""")
    Double averageCompletedTransfer(@Param("accountId") UUID accountId, @Param("since") Instant since);

    @Query("""
        select count(distinct t.receiverWalletId) from Transaction t
        where t.initiatorAccountId = :accountId and t.type = com.digitalwallet.payment.domain.TransactionType.TRANSFER
          and t.status = com.digitalwallet.payment.domain.TransactionStatus.COMPLETED and t.createdAt >= :since""")
    int distinctRecipients(@Param("accountId") UUID accountId, @Param("since") Instant since);

    @Query("""
        select count(distinct t.senderWalletId) from Transaction t
        where t.receiverWalletId = :receiver and t.type = com.digitalwallet.payment.domain.TransactionType.TRANSFER
          and t.status = com.digitalwallet.payment.domain.TransactionStatus.COMPLETED and t.createdAt >= :since""")
    int distinctSenders(@Param("receiver") UUID receiver, @Param("since") Instant since);

    @Query("""
        select max(t.createdAt) from Transaction t
        where t.initiatorAccountId = :accountId and t.type = com.digitalwallet.payment.domain.TransactionType.DEPOSIT
          and t.status = com.digitalwallet.payment.domain.TransactionStatus.COMPLETED""")
    Instant lastCompletedDeposit(@Param("accountId") UUID accountId);

    List<Transaction> findTop50ByStatusAndUpdatedAtBefore(TransactionStatus status, Instant before);

    /** PROCESSING transactions whose retry backoff has elapsed (audit BH-13), oldest first. */
    @Query("""
        select t from Transaction t
        where t.status = com.digitalwallet.payment.domain.TransactionStatus.PROCESSING and t.updatedAt < :before
          and (t.nextAttemptAt is null or t.nextAttemptAt <= :now)
        order by t.updatedAt""")
    List<Transaction> findProcessingDueForRetry(@Param("before") Instant before, @Param("now") Instant now,
                                                org.springframework.data.domain.Pageable page);

    List<Transaction> findTop100ByStatusInAndCreatedAtBefore(Collection<TransactionStatus> statuses, Instant before);
}
