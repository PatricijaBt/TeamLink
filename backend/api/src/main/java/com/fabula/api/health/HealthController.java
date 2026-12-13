package com.fabula.api.health;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "System")
public class HealthController {
    private final JdbcClient jdbc;

    public HealthController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Health(String status, String database, Instant time) {}

    @GetMapping("/health")
    @Operation(summary = "Liveness and database check")
    public Health health() {
        jdbc.sql("SELECT 1").query(Integer.class).single();
        return new Health("ok", "ok", Instant.now());
    }
}
