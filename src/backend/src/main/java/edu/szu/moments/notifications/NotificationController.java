package edu.szu.moments.notifications;

import edu.szu.moments.api.ApiResponse;
import edu.szu.moments.api.PageData;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestParam;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {
    private final NotificationService notifications;

    public NotificationController(NotificationService notifications) {
        this.notifications = notifications;
    }

    @GetMapping
    public ApiResponse<PageData<NotificationService.NotificationView>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.ok(notifications.list(page, pageSize));
    }

    @GetMapping("/unread-count")
    public ApiResponse<Long> unreadCount() {
        return ApiResponse.ok(notifications.unreadCount());
    }

    @PutMapping("/read-all")
    public ApiResponse<Integer> markAllRead() {
        return ApiResponse.ok(notifications.markAllRead());
    }

    @PutMapping("/{id}/read")
    public ApiResponse<Integer> markRead(@PathVariable long id) {
        return ApiResponse.ok(notifications.markRead(id));
    }
}
