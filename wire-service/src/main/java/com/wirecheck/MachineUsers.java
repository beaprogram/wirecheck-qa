package com.wirecheck;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Keeps the two machine users of a hosted demo in step with the configuration. The service receives only bcrypt
 * hashes, so the passwords stay with the pipeline. Without a hash, the user does not exist.
 */
@Component
class MachineUsers implements InitializingBean {
    static final String PAT = "pat";
    static final String RESET = "demo-reset";
    private final JdbcClient jdbc;
    private final String patHash;
    private final String resetHash;

    MachineUsers(JdbcClient jdbc, @Value("${wirecheck.pat.password-hash}") String patHash,
                 @Value("${wirecheck.reset.password-hash}") String resetHash) {
        this.jdbc = jdbc;
        this.patHash = patHash;
        this.resetHash = resetHash;
    }

    /** Runs before the app accepts requests. */
    @Override
    public void afterPropertiesSet() {
        apply();
    }

    void apply() {
        apply(PAT, "VIEWER", patHash);
        apply(RESET, "OPERATOR", resetHash);
    }

    private void apply(String username, String role, String hash) {
        if (hash.isEmpty()) {
            jdbc.sql("DELETE FROM demo_users WHERE username = :name AND role = :role")
                    .param("name", username).param("role", role).update();
            return;
        }
        if (!hash.matches("\\$2[aby]\\$1[0-9]\\$[./A-Za-z0-9]{53}")) {
            throw new IllegalArgumentException("The password hash of " + username + " must be bcrypt with a cost of 10 to 19.");
        }
        jdbc.sql("""
                INSERT INTO demo_users (username, password_hash, role) VALUES (:name, :hash, :role)
                ON CONFLICT (username) DO UPDATE SET password_hash = excluded.password_hash, role = excluded.role
                """).param("name", username).param("hash", hash).param("role", role).update();
    }
}
