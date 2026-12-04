package com.seatsurge.queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import com.seatsurge.support.IntegrationTest;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class WaitingRoomTest extends IntegrationTest {

    @Autowired
    private WaitingRoomService waitingRoom;

    @Test
    void buyersQueueInArrivalOrderAndCanOnlyBuyOnceAdmitted() throws Exception {
        UUID eventId = newEventOnSale(1, 2, true);
        List<Long> seats = seatIds(eventId);
        Account first = newBuyer();
        Account second = newBuyer();

        // Skipping the line is not possible.
        mvc.perform(holdRequest(first, eventId, newKey(), seats.subList(0, 1)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_ADMITTED"));
        mvc.perform(get("/api/v1/events/{eventId}/queue", eventId).header("Authorization", first.bearer()))
                .andExpect(jsonPath("$.state").value("NOT_QUEUED"));

        mvc.perform(post("/api/v1/events/{eventId}/queue", eventId).header("Authorization", first.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("WAITING"))
                .andExpect(jsonPath("$.position").value(1));
        mvc.perform(post("/api/v1/events/{eventId}/queue", eventId).header("Authorization", second.bearer()))
                .andExpect(jsonPath("$.position").value(2));
        // Joining again keeps your place rather than sending you to the back.
        mvc.perform(post("/api/v1/events/{eventId}/queue", eventId).header("Authorization", first.bearer()))
                .andExpect(jsonPath("$.position").value(1));

        waitingRoom.admitNextBatch();

        mvc.perform(get("/api/v1/events/{eventId}/queue", eventId).header("Authorization", first.bearer()))
                .andExpect(jsonPath("$.state").value("ADMITTED"));
        assertThat(waitingRoom.isAdmitted(eventId, second.id())).isTrue();
        hold(first, eventId, seats.subList(0, 1));
    }

    @Test
    void eventsWithoutAWaitingRoomReportThatNoneIsRequired() throws Exception {
        UUID eventId = newEventOnSale(1, 1, false);

        mvc.perform(post("/api/v1/events/{eventId}/queue", eventId).header("Authorization", newBuyer().bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("NOT_REQUIRED"));
    }
}
