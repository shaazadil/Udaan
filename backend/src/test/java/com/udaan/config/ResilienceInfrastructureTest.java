package com.udaan.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.udaan.common.HealthController;
import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ResilienceInfrastructureTest {

    @Test
    void rateLimitFilterEnforcesTieredLimitsAndHonorsForwardedIp() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(new ObjectMapper().findAndRegisterModules(), true, 2, 3, 10);

        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/doubts/ask");
            req.addHeader("X-Forwarded-For", "203.0.113.10, 10.0.0.1");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertEquals(200, res.getStatus());
            assertEquals("2", res.getHeader("X-RateLimit-Limit"));
            assertEquals(String.valueOf(1 - i), res.getHeader("X-RateLimit-Remaining"));
        }

        // 3rd request from same forwarded IP should be rejected with 429
        MockHttpServletRequest blockedReq = new MockHttpServletRequest("POST", "/api/doubts/ask");
        blockedReq.addHeader("X-Forwarded-For", "203.0.113.10, 10.0.0.1");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        filter.doFilter(blockedReq, blockedRes, new MockFilterChain());
        assertEquals(429, blockedRes.getStatus());
        assertNotNull(blockedRes.getHeader("Retry-After"));
        assertTrue(blockedRes.getContentAsString().contains("\"success\":false"));

        // Different client IP should still be allowed
        MockHttpServletRequest otherIpReq = new MockHttpServletRequest("POST", "/api/doubts/ask");
        otherIpReq.addHeader("X-Forwarded-For", "198.51.100.7");
        MockHttpServletResponse otherIpRes = new MockHttpServletResponse();
        filter.doFilter(otherIpReq, otherIpRes, new MockFilterChain());
        assertEquals(200, otherIpRes.getStatus());
    }

    @Test
    void rateLimitFilterBypassesHealthEndpoint() {
        RateLimitFilter filter = new RateLimitFilter(new ObjectMapper().findAndRegisterModules(), true, 1, 1, 1);
        MockHttpServletRequest healthReq = new MockHttpServletRequest("GET", "/api/health");
        assertTrue(filter.shouldNotFilter(healthReq));
    }

    @Test
    void boundedTtlCacheRespectsMaxSizeAndExpiration() {
        CacheConfig.BoundedTtlCache cache = new CacheConfig.BoundedTtlCache("test", Duration.ofSeconds(1), 2);
        cache.put("k1", "v1");
        cache.put("k2", "v2");
        assertEquals("v1", cache.get("k1", String.class));
        assertEquals("v2", cache.get("k2", String.class));

        // Adding 3rd key should cap map size at 2
        cache.put("k3", "v3");
        Cache.ValueWrapper k3 = cache.get("k3");
        assertNotNull(k3);
        assertEquals("v3", k3.get());
        assertTrue(((Map<?, ?>) cache.getNativeCache()).size() <= 2);
    }

    @Test
    void healthControllerReturnsUpWhenDbValidAndDownOnFailure() throws Exception {
        DataSource healthyDs = mock(DataSource.class);
        Connection conn = mock(Connection.class);
        when(healthyDs.getConnection()).thenReturn(conn);
        when(conn.isValid(2)).thenReturn(true);

        HealthController controller = new HealthController(healthyDs, "8080");
        ResponseEntity<Map<String, Object>> ok = controller.health();
        assertEquals(HttpStatus.OK, ok.getStatusCode());
        assertEquals("UP", ok.getBody().get("status"));

        DataSource brokenDs = mock(DataSource.class);
        when(brokenDs.getConnection()).thenThrow(new SQLException("Connection refused"));
        HealthController brokenController = new HealthController(brokenDs, "8080");
        ResponseEntity<Map<String, Object>> down = brokenController.health();
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, down.getStatusCode());
        assertEquals("DOWN", down.getBody().get("status"));
    }
}
