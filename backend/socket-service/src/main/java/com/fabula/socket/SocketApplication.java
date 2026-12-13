package com.fabula.socket;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Fabula Socket Service: a separate, independently deployable service that holds the WebSocket
 * connections and delivers real-time events (system description 4.1 and 4.5.3).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class SocketApplication {
    public static void main(String[] args) {
        SpringApplication.run(SocketApplication.class, args);
    }
}
