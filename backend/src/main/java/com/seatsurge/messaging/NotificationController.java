package com.seatsurge.messaging;

import java.util.List;

import com.seatsurge.auth.AuthenticatedUser;
import com.seatsurge.messaging.NotificationRepository.Notification;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class NotificationController {

    private static final int LIMIT = 50;

    private final NotificationRepository notifications;

    public NotificationController(NotificationRepository notifications) {
        this.notifications = notifications;
    }

    @GetMapping("/api/v1/me/notifications")
    public List<Notification> mine(@AuthenticationPrincipal Jwt jwt) {
        return notifications.findRecentByUser(AuthenticatedUser.from(jwt).id(), LIMIT);
    }
}
