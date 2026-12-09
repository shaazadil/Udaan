package com.udaan.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.udaan.common.ApiResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lightweight, proxy-aware sliding-window rate limiter for /api/** endpoints.
 * Applies stricter limits to expensive AI/PDF-upload and authentication endpoints,
 * while exempting health probes and CORS preflight requests.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RateLimitFilter extends OncePerRequestFilter {

    private static final long WINDOW_MS = 60_000L;
    private static final int MAX_TRACKED_KEYS = 10_000;

    private final ObjectMapper objectMapper;
    private final boolean enabled;
    private final int aiLimitPerMinute;
    private final int authLimitPerMinute;
    private final int generalLimitPerMinute;

    private final ConcurrentHashMap<String, WindowCounter> counters = new ConcurrentHashMap<>();

    public RateLimitFilter(
            ObjectMapper objectMapper,
            @Value("${udaan.rate-limit.enabled:true}") boolean enabled,
            @Value("${udaan.rate-limit.ai-per-minute:25}") int aiLimitPerMinute,
            @Value("${udaan.rate-limit.auth-per-minute:30}") int authLimitPerMinute,
            @Value("${udaan.rate-limit.general-per-minute:180}") int generalLimitPerMinute) {
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.aiLimitPerMinute = Math.max(1, aiLimitPerMinute);
        this.authLimitPerMinute = Math.max(1, authLimitPerMinute);
        this.generalLimitPerMinute = Math.max(1, generalLimitPerMinute);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!enabled) return true;
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) return true;
        String path = request.getRequestURI();
        return path == null
                || !path.startsWith("/api/")
                || "/api/health".equals(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        Tier tier = resolveTier(request.getMethod(), request.getRequestURI());
        String clientIp = extractClientIp(request);
        String userId = request.getParameter("userId");
        String bucketKey = tier.name + ":" + clientIp + (tier == Tier.AI_AND_UPLOAD && userId != null ? ":u" + userId : "");

        int limit = switch (tier) {
            case AI_AND_UPLOAD -> aiLimitPerMinute;
            case AUTH -> authLimitPerMinute;
            case GENERAL -> generalLimitPerMinute;
        };

        long now = System.currentTimeMillis();
        if (counters.size() > MAX_TRACKED_KEYS) {
            evictExpired(now);
        }

        WindowCounter counter = counters.computeIfAbsent(bucketKey, k -> new WindowCounter(now));
        Decision decision = counter.tryAcquire(now, limit);

        response.setHeader("X-RateLimit-Limit", String.valueOf(limit));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(decision.remaining));
        response.setHeader("X-RateLimit-Reset", String.valueOf(decision.resetEpochSeconds));

        if (!decision.allowed) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader("Retry-After", String.valueOf(decision.retryAfterSeconds));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            String msg = "Rate limit exceeded for " + tier.label + ". Please retry in " + decision.retryAfterSeconds + "s.";
            try {
                ApiResponse<Void> body = ApiResponse.error(msg);
                response.getWriter().write(objectMapper.writeValueAsString(body));
            } catch (Exception ex) {
                response.getWriter().write("{\"success\":false,\"message\":\"" + msg + "\"}");
            }
            return;
        }

        filterChain.doFilter(request, response);
    }

    private Tier resolveTier(String method, String uri) {
        if (uri.startsWith("/api/auth/login") || uri.startsWith("/api/auth/register")) {
            return Tier.AUTH;
        }
        if ("POST".equalsIgnoreCase(method) && (
                uri.equals("/api/career/analyze")
                        || uri.equals("/api/resumes/upload")
                        || uri.equals("/api/interviews")
                        || uri.matches("^/api/interviews/\\d+/(answers|chat)$")
                        || uri.equals("/api/doubts/ask")
                        || uri.equals("/api/knowledge/ask")
                        || uri.equals("/api/knowledge/revision-questions")
                        || uri.equals("/api/roadmaps"))) {
            return Tier.AI_AND_UPLOAD;
        }
        return Tier.GENERAL;
    }

    private String extractClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String first = forwarded.split(",")[0].trim();
            if (!first.isEmpty()) return first;
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }
        return request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
    }

    private void evictExpired(long now) {
        Iterator<Map.Entry<String, WindowCounter>> it = counters.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue().isExpired(now)) {
                it.remove();
            }
        }
    }

    private enum Tier {
        AI_AND_UPLOAD("ai", "AI & upload operations"),
        AUTH("auth", "authentication requests"),
        GENERAL("general", "API requests");

        final String name;
        final String label;

        Tier(String name, String label) {
            this.name = name;
            this.label = label;
        }
    }

    private static final class WindowCounter {
        private long windowStart;
        private int count;

        WindowCounter(long windowStart) {
            this.windowStart = windowStart;
        }

        synchronized Decision tryAcquire(long now, int limit) {
            if (now - windowStart >= WINDOW_MS) {
                windowStart = now;
                count = 0;
            }
            long resetMs = windowStart + WINDOW_MS;
            long resetEpochSeconds = resetMs / 1000L;
            if (count < limit) {
                count++;
                return new Decision(true, limit - count, 0L, resetEpochSeconds);
            }
            long retryAfterSec = Math.max(1L, (resetMs - now + 999L) / 1000L);
            return new Decision(false, 0, retryAfterSec, resetEpochSeconds);
        }

        synchronized boolean isExpired(long now) {
            return now - windowStart >= WINDOW_MS * 2;
        }
    }

    private record Decision(boolean allowed, int remaining, long retryAfterSeconds, long resetEpochSeconds) {}
}
