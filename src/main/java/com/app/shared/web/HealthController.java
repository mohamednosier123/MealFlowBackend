package com.app.shared.web;

import java.time.OffsetDateTime;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The plain health line a monitor reads: the service is up and the database answers. It carries no company data, so it
 * needs no token: a monitor that gets a 401 reads a running server as down.
 */
@RestController
class HealthController {

    private final JdbcTemplate db;

    HealthController(JdbcTemplate db) { this.db = db; }

    @GetMapping("/api/v1/health")
    Map<String, Object> health() {
        boolean dbUp;
        try {
            db.queryForObject("select 1", Integer.class);
            dbUp = true;
        } catch (RuntimeException ex) {
            dbUp = false;
        }
        return Map.of("status", dbUp ? "UP" : "DEGRADED", "db", dbUp ? "UP" : "DOWN", "at", OffsetDateTime.now().toString());
    }
}
