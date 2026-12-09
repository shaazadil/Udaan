package com.udaan.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.sql.Connection;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Load-balancer readiness & liveness endpoint verifying both JVM responsiveness
 * and active MySQL/H2 connection pool health without requiring spring-boot-starter-actuator.
 */
@RestController
public class HealthController {

    private final DataSource dataSource;
    private final String serverPort;

    public HealthController(DataSource dataSource,
                            @Value("${server.port:8080}") String serverPort) {
        this.dataSource = dataSource;
        this.serverPort = serverPort;
    }

    @GetMapping({"/api/health", "/actuator/health"})
    public ResponseEntity<Map<String, Object>> health() {
        boolean dbUp = false;
        String dbError = null;
        try (Connection conn = dataSource.getConnection()) {
            dbUp = conn != null && conn.isValid(2);
        } catch (Exception ex) {
            dbError = ex.getMessage();
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", dbUp ? "UP" : "DOWN");
        payload.put("database", dbUp ? "UP" : "DOWN");
        if (dbError != null) {
            payload.put("error", dbError);
        }
        payload.put("instancePort", serverPort);
        payload.put("timestamp", Instant.now().toString());

        return ResponseEntity
                .status(dbUp ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE)
                .body(payload);
    }
}
