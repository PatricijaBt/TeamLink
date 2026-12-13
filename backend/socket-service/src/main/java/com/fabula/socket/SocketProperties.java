package com.fabula.socket;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param allowedOrigins  comma-separated browser origins allowed to connect, or *
 * @param awayAfter       no activity for this long turns ONLINE into AWAY (FR-MSG-11: 5 minutes)
 * @param outboxRetention delivered outbox rows older than this are deleted
 */
@ConfigurationProperties("fabula.socket")
public record SocketProperties(String allowedOrigins, Duration awayAfter, Duration outboxRetention) {}
