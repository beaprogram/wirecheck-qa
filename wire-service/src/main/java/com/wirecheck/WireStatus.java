package com.wirecheck;

import java.util.Set;

public enum WireStatus {
    RECEIVED, VALIDATED, PENDING_APPROVAL, APPROVED, RELEASED, SETTLED, REJECTED, ON_HOLD, RETURNED;

    void requireTransitionTo(WireStatus next) {
        Set<WireStatus> allowed = switch (this) {
            case RECEIVED -> Set.of(VALIDATED, ON_HOLD);
            case VALIDATED -> Set.of(PENDING_APPROVAL, APPROVED, REJECTED, ON_HOLD);
            case PENDING_APPROVAL -> Set.of(APPROVED, REJECTED, ON_HOLD);
            case APPROVED -> Set.of(RELEASED, ON_HOLD);
            case ON_HOLD -> Set.of(RECEIVED, VALIDATED, PENDING_APPROVAL, APPROVED, REJECTED);
            case RELEASED -> Set.of(SETTLED, REJECTED);
            case SETTLED -> Set.of(RETURNED);
            case REJECTED, RETURNED -> Set.of();
        };
        if (!allowed.contains(next)) {
            throw WireProblem.conflict("INVALID_TRANSITION", "Cannot move from " + this + " to " + next + ".");
        }
    }
}
