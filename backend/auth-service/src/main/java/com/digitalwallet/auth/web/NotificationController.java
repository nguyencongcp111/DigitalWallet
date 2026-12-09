package com.digitalwallet.auth.web;

import com.digitalwallet.auth.service.NotificationService;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/notifications")
public class NotificationController {
    private final NotificationService notifications;

    public NotificationController(NotificationService notifications) { this.notifications = notifications; }

    @GetMapping
    public NotificationService.NotificationList list(@RequestHeader("X-Account-Id") UUID accountId,
                                                     @RequestParam(defaultValue = "20") int limit) {
        return notifications.list(accountId, limit);
    }

    @PostMapping("/{id}/read")
    public NotificationService.NotificationDto read(@RequestHeader("X-Account-Id") UUID accountId, @PathVariable UUID id) {
        return notifications.markRead(accountId, id);
    }

    @PostMapping("/read-all")
    public Map<String, String> readAll(@RequestHeader("X-Account-Id") UUID accountId) {
        notifications.markAllRead(accountId);
        return Map.of("message", "Đã đánh dấu tất cả là đã đọc");
    }
}
