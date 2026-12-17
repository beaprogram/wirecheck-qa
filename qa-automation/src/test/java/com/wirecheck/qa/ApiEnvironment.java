package com.wirecheck.qa;

import java.net.URI;
import java.util.Locale;

record ApiEnvironment(String origin, String fixtureKey) {
    static ApiEnvironment load() {
        URI url = URI.create(require("BASE_URL"));
        if (url.getHost() == null || url.getRawUserInfo() != null || url.getRawQuery() != null
                || url.getRawFragment() != null || !url.getPath().matches("/?")
                || !("http".equals(url.getScheme()) || "https".equals(url.getScheme()))) {
            throw new IllegalArgumentException("BASE_URL must be an HTTP origin without a path or credentials.");
        }
        return new ApiEnvironment(url.getScheme() + "://" + url.getRawAuthority(), System.getenv("WIRECHECK_QA_KEY"));
    }

    Credentials credentials(Role role) {
        String prefix = "WIRECHECK_" + role.name().toUpperCase(Locale.ROOT);
        return new Credentials(require(prefix + "_USERNAME"), require(prefix + "_PASSWORD"));
    }

    private static String require(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Required API test variable is missing: " + name);
        }
        return value;
    }

    enum Role { MAKER, CHECKER, COMPLIANCE, DUAL, PAT }
    record Credentials(String username, String password) {}
}
