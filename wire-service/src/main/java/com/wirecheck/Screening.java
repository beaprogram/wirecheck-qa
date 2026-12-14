package com.wirecheck;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

import org.springframework.stereotype.Component;

@Component
final class Screening {
    private final WireStore store;

    Screening(WireStore store) {
        this.store = store;
    }

    boolean potentialDuplicate(WireRequest request, Instant now) {
        return store.hasDuplicate(request, now.minus(Duration.ofHours(24)), now);
    }

    boolean watchlistHit(String name) {
        return store.isWatchlisted(name.strip().toLowerCase(Locale.ROOT));
    }
}
