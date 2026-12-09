package com.udaan.config;

import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.support.SimpleValueWrapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bounded, TTL-expiring in-memory CacheManager using Spring's Cache abstraction
 * without external dependencies. Prevents unbounded heap growth while reducing
 * duplicate MySQL catalog queries and repeated Groq LLM role-competency calls.
 */
@Configuration
@EnableCaching
public class CacheConfig {

    public static final String CACHE_SKILLS_CATALOG = "skillsCatalog";
    public static final String CACHE_KNOWLEDGE_TAGS = "knowledgeTags";
    public static final String CACHE_ROLE_COMPETENCIES = "roleCompetencies";

    @Bean
    public CacheManager cacheManager() {
        Map<String, Cache> caches = new LinkedHashMap<>();
        caches.put(CACHE_SKILLS_CATALOG, new BoundedTtlCache(CACHE_SKILLS_CATALOG, Duration.ofMinutes(10), 200));
        caches.put(CACHE_KNOWLEDGE_TAGS, new BoundedTtlCache(CACHE_KNOWLEDGE_TAGS, Duration.ofMinutes(10), 500));
        caches.put(CACHE_ROLE_COMPETENCIES, new BoundedTtlCache(CACHE_ROLE_COMPETENCIES, Duration.ofMinutes(30), 500));
        return new StaticCacheManager(caches);
    }

    private static final class StaticCacheManager implements CacheManager {
        private final Map<String, Cache> caches;

        StaticCacheManager(Map<String, Cache> caches) {
            this.caches = Collections.unmodifiableMap(caches);
        }

        @Override
        public Cache getCache(String name) {
            return caches.get(name);
        }

        @Override
        public Collection<String> getCacheNames() {
            return caches.keySet();
        }
    }

    public static final class BoundedTtlCache implements Cache {
        private static final Object NULL_SENTINEL = new Object();

        private final String name;
        private final long ttlMs;
        private final int maxSize;
        private final ConcurrentHashMap<Object, CacheEntry> store = new ConcurrentHashMap<>();

        public BoundedTtlCache(String name, Duration ttl, int maxSize) {
            this.name = name;
            this.ttlMs = Math.max(1000L, ttl.toMillis());
            this.maxSize = Math.max(1, maxSize);
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public Object getNativeCache() {
            return store;
        }

        @Override
        public ValueWrapper get(Object key) {
            CacheEntry entry = store.get(key);
            if (entry == null) return null;
            if (entry.isExpired(System.currentTimeMillis())) {
                store.remove(key, entry);
                return null;
            }
            Object val = entry.value == NULL_SENTINEL ? null : entry.value;
            return new SimpleValueWrapper(val);
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> T get(Object key, Class<T> type) {
            ValueWrapper wrapper = get(key);
            if (wrapper == null) return null;
            Object value = wrapper.get();
            if (type != null && value != null && !type.isInstance(value)) {
                throw new IllegalStateException("Cached value is not of expected type [" + type.getName() + "]: " + value);
            }
            return (T) value;
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> T get(Object key, Callable<T> valueLoader) {
            ValueWrapper existing = get(key);
            if (existing != null) {
                return (T) existing.get();
            }
            try {
                T loaded = valueLoader.call();
                put(key, loaded);
                return loaded;
            } catch (Exception e) {
                throw new ValueRetrievalException(key, valueLoader, e);
            }
        }

        @Override
        public void put(Object key, Object value) {
            long now = System.currentTimeMillis();
            if (store.size() >= maxSize && !store.containsKey(key)) {
                evictExpiredOrOldest(now);
            }
            Object stored = value == null ? NULL_SENTINEL : value;
            store.put(key, new CacheEntry(stored, now + ttlMs, now));
        }

        @Override
        public void evict(Object key) {
            store.remove(key);
        }

        @Override
        public void clear() {
            store.clear();
        }

        private void evictExpiredOrOldest(long now) {
            Object oldestKey = null;
            long oldestTs = Long.MAX_VALUE;
            Iterator<Map.Entry<Object, CacheEntry>> it = store.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<Object, CacheEntry> e = it.next();
                if (e.getValue().isExpired(now)) {
                    it.remove();
                } else if (e.getValue().createdAt < oldestTs) {
                    oldestTs = e.getValue().createdAt;
                    oldestKey = e.getKey();
                }
            }
            if (store.size() >= maxSize && oldestKey != null) {
                store.remove(oldestKey);
            }
        }

        private record CacheEntry(Object value, long expiresAt, long createdAt) {
            boolean isExpired(long now) {
                return now >= expiresAt;
            }
        }
    }
}
