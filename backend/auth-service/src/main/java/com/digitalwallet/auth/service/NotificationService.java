package com.digitalwallet.auth.service;

import com.digitalwallet.auth.common.ApiException;
import com.digitalwallet.auth.domain.Notification;
import com.digitalwallet.auth.domain.NotificationRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** In-app notifications (UC10 / UC11): stored per account, shown in the notification bell. */
@Service
public class NotificationService {
    public static final String ACTION_VERIFY_EMAIL = "VERIFY_EMAIL";

    public record NotificationDto(UUID notificationId, String type, String title, String message, String action,
                                  boolean read, Instant createdAt) {
        static NotificationDto of(Notification n) {
            return new NotificationDto(n.getId(), n.getType(), n.getTitle(), n.getMessage(), n.getAction(),
                    n.getReadAt() != null, n.getCreatedAt());
        }
    }

    public record NotificationList(List<NotificationDto> items, long unreadCount) {}

    private final NotificationRepository repo;

    public NotificationService(NotificationRepository repo) { this.repo = repo; }

    @Transactional
    public void notify(UUID accountId, String type, String title, String message, String action) {
        repo.save(new Notification(accountId, type, title, message, action));
    }

    @Transactional(readOnly = true)
    public NotificationList list(UUID accountId, int limit) {
        List<NotificationDto> items = repo.findByAccountIdOrderByCreatedAtDesc(accountId,
                PageRequest.of(0, Math.min(Math.max(limit, 1), 50))).stream().map(NotificationDto::of).toList();
        return new NotificationList(items, repo.countByAccountIdAndReadAtIsNull(accountId));
    }

    @Transactional
    public NotificationDto markRead(UUID accountId, UUID id) {
        Notification n = repo.findById(id).filter(x -> x.getAccountId().equals(accountId))
                .orElseThrow(() -> ApiException.notFound("NOTIFICATION_NOT_FOUND", "Không tìm thấy thông báo"));
        n.markRead();
        return NotificationDto.of(n);
    }

    @Transactional
    public void markAllRead(UUID accountId) { repo.markAllRead(accountId); }

    @Transactional
    public void resolveAction(UUID accountId, String action) { repo.markReadByAction(accountId, action); }
}
