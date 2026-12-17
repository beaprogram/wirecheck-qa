package com.wirecheck;

import java.time.Duration;
import java.text.Normalizer;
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
        return store.isWatchlisted(normalize(name));
    }

    /**
     * The form a watchlist name is stored and compared in. Accents, compatibility forms such as full-width letters,
     * invisible format characters, case, and punctuation or spacing do not change a name, so they cannot avoid a match.
     * Extra words, such as a company suffix, still do: that needs fuzzy matching, which this demo does not have.
     */
    static String normalize(String name) {
        String decomposed = Normalizer.normalize(name, Normalizer.Form.NFKD).replaceAll("[\\p{M}\\p{Cf}]", "");
        return decomposed.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
    }
}
