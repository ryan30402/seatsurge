package com.seatsurge.queue;

import java.util.UUID;

import com.seatsurge.auth.AuthenticatedUser;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/events/{eventId}/queue")
public class WaitingRoomController {

    private final WaitingRoomService waitingRoom;

    public WaitingRoomController(WaitingRoomService waitingRoom) {
        this.waitingRoom = waitingRoom;
    }

    @PostMapping
    public QueueStatus join(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID eventId) {
        return waitingRoom.join(eventId, AuthenticatedUser.from(jwt).id());
    }

    /** Polled by the browser while waiting. One O(log n) Redis lookup, no database access. */
    @GetMapping
    public QueueStatus status(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID eventId) {
        return waitingRoom.status(eventId, AuthenticatedUser.from(jwt).id());
    }
}
