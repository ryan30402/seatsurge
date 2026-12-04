package com.seatsurge.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.seatsurge.catalog.EventDtos.SectionSpec;
import com.seatsurge.catalog.SeatLayout.NewSeat;
import com.seatsurge.common.ApiException;

import org.junit.jupiter.api.Test;

class SeatLayoutTest {

    @Test
    void rowLabelsFollowSpreadsheetColumnNaming() {
        assertThat(SeatLayout.rowLabel(0)).isEqualTo("A");
        assertThat(SeatLayout.rowLabel(25)).isEqualTo("Z");
        assertThat(SeatLayout.rowLabel(26)).isEqualTo("AA");
        assertThat(SeatLayout.rowLabel(27)).isEqualTo("AB");
        assertThat(SeatLayout.rowLabel(701)).isEqualTo("ZZ");
        assertThat(SeatLayout.rowLabel(702)).isEqualTo("AAA");
    }

    @Test
    void expandsEverySectionIntoIndividuallyPricedSeats() {
        List<NewSeat> seats = SeatLayout.generate(List.of(
                new SectionSpec("Floor", 2, 3, 9000),
                new SectionSpec("Balcony", 1, 2, 4000)));

        assertThat(seats).hasSize(8);
        assertThat(seats.get(0)).isEqualTo(new NewSeat("Floor", "A", 1, 9000));
        assertThat(seats.get(5)).isEqualTo(new NewSeat("Floor", "B", 3, 9000));
        assertThat(seats.get(7)).isEqualTo(new NewSeat("Balcony", "A", 2, 4000));
    }

    @Test
    void rejectsDuplicateSectionNamesIgnoringCase() {
        assertThatThrownBy(() -> SeatLayout.generate(List.of(
                new SectionSpec("Floor", 1, 1, 100),
                new SectionSpec("floor", 1, 1, 100))))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("unique");
    }

    @Test
    void rejectsLayoutsLargerThanTheSeatLimit() {
        assertThatThrownBy(() -> SeatLayout.generate(List.of(new SectionSpec("Huge", 500, 500, 100))))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("at most");
    }
}
