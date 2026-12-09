package com.digitalwallet.auth.domain;

import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NotificationRepository extends JpaRepository<Notification, UUID> {
    List<Notification> findByAccountIdOrderByCreatedAtDesc(UUID accountId, Pageable pageable);

    long countByAccountIdAndReadAtIsNull(UUID accountId);

    @Modifying
    @Query("update Notification n set n.readAt = current_timestamp where n.accountId = :accountId and n.readAt is null")
    int markAllRead(@Param("accountId") UUID accountId);

    @Modifying
    @Query("""
        update Notification n set n.readAt = current_timestamp
        where n.accountId = :accountId and n.action = :action and n.readAt is null""")
    int markReadByAction(@Param("accountId") UUID accountId, @Param("action") String action);
}
