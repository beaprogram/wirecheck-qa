package com.wirecheck;

import java.time.Instant;

public record WireEvent(long id, WireStatus fromStatus, WireStatus toStatus, String actor, String reason,
                        Instant timestamp) {
}
