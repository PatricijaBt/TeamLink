package com.fabula.socket;

import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HealthController {
    private final JdbcClient jdbc;
    private final Connections connections;

    public HealthController(JdbcClient jdbc, Connections connections) {
        this.jdbc = jdbc;
        this.connections = connections;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        jdbc.sql("SELECT 1").query(Integer.class).single();
        return Map.of("status", "ok", "connections", connections.all().size());
    }
}
