package com.trendvane.shared;

import java.util.List;

/** One page of a newest-first list, with the total so clients can show "21–40 of 73". */
public record Paged<T>(long total, int page, int size, List<T> items) {

    /** Row offset for a page; negative pages read as 0, and long math keeps huge page numbers from overflowing. */
    public static long offset(int page, int size) {
        return (long) Math.max(page, 0) * size;
    }
}
