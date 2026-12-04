package com.seatsurge.common;

import java.util.List;

/** Stable paging envelope; avoids leaking Spring Data's {@code Page} JSON shape into the API contract. */
public record PageResponse<T>(List<T> items, int page, int size, long total) {
}
