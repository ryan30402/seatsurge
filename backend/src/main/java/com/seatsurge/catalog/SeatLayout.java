package com.seatsurge.catalog;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.seatsurge.catalog.EventDtos.SectionSpec;
import com.seatsurge.common.ApiException;

/** Expands "section A: 10 rows of 20 at $50" into individual seats. Pure logic, no I/O. */
public final class SeatLayout {

    public static final int MAX_SEATS_PER_EVENT = 50_000;

    public record NewSeat(String section, String rowLabel, int seatNumber, int priceCents) {
    }

    private SeatLayout() {
    }

    public static List<NewSeat> generate(List<SectionSpec> sections) {
        long total = sections.stream().mapToLong(s -> (long) s.rows() * s.seatsPerRow()).sum();
        if (total > MAX_SEATS_PER_EVENT) {
            throw ApiException.badRequest("TOO_MANY_SEATS",
                    "An event can have at most " + MAX_SEATS_PER_EVENT + " seats, requested " + total);
        }
        Set<String> names = new HashSet<>();
        List<NewSeat> seats = new ArrayList<>((int) total);
        for (SectionSpec section : sections) {
            String name = section.name().trim();
            if (!names.add(name.toLowerCase())) {
                throw ApiException.badRequest("DUPLICATE_SECTION", "Section names must be unique: " + name);
            }
            for (int row = 0; row < section.rows(); row++) {
                String rowLabel = rowLabel(row);
                for (int number = 1; number <= section.seatsPerRow(); number++) {
                    seats.add(new NewSeat(name, rowLabel, number, section.priceCents()));
                }
            }
        }
        return seats;
    }

    /** 0 -> A, 25 -> Z, 26 -> AA, 27 -> AB ... the same scheme spreadsheets use for columns. */
    static String rowLabel(int index) {
        StringBuilder label = new StringBuilder();
        int n = index;
        do {
            label.append((char) ('A' + n % 26));
            n = n / 26 - 1;
        } while (n >= 0);
        return label.reverse().toString();
    }
}
