package com.isaacggr.goldforge.config;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Limitador de taxa em memória baseado em janela deslizante exata (Sliding Window Log).
 * Separa buckets de IP dos buckets por conta/e-mail para impedir que rotação de IPs
 * remova a proteção anti-brute-force de uma conta específica.
 */
@Component
public class SlidingWindowRateLimiter {

    public record RateLimitDecision(
            boolean allowed,
            int limit,
            int remaining,
            long retryAfterSeconds
    ) {}

    private static final class WindowBucket {
        private final ArrayDeque<Long> timestampsMillis = new ArrayDeque<>();
        private volatile long lastAccessMillis;
        private volatile long expiresAtMillis;
    }

    private record BucketSnapshot(String key, long lastAccessMillis) {}

    private final Clock clock;
    private final int maxTrackedKeys;
    private final ConcurrentHashMap<String, WindowBucket> primaryBuckets = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, WindowBucket> accountBuckets = new ConcurrentHashMap<>();
    private final AtomicLong operationCounter = new AtomicLong(0);

    @Autowired
    public SlidingWindowRateLimiter(RateLimitProperties properties) {
        this(Clock.systemUTC(), properties.getMaxTrackedKeys());
    }

    public SlidingWindowRateLimiter(Clock clock, int maxTrackedKeys) {
        this.clock = clock;
        this.maxTrackedKeys = Math.max(1, maxTrackedKeys);
    }

    public RateLimitDecision tryConsume(String key, int maxRequests, Duration window) {
        int safeLimit = Math.max(1, maxRequests);
        long windowMillis = Math.max(1L, window.toMillis());
        long nowMillis = clock.millis();

        ConcurrentHashMap<String, WindowBucket> targetMap = selectBucketMap(key);
        cleanupIfNeeded(targetMap, key, nowMillis);

        final RateLimitDecision[] decisionHolder = new RateLimitDecision[1];
        targetMap.compute(key, (ignored, existing) -> {
            WindowBucket bucket = existing != null ? existing : new WindowBucket();
            evictExpiredTimestamps(bucket, nowMillis - windowMillis);
            bucket.lastAccessMillis = nowMillis;
            bucket.expiresAtMillis = nowMillis + windowMillis;

            if (bucket.timestampsMillis.size() >= safeLimit) {
                long oldestMillis = bucket.timestampsMillis.peekFirst();
                long waitMillis = Math.max(1L, (oldestMillis + windowMillis) - nowMillis);
                long retryAfterSeconds = Math.max(1L, (waitMillis + 999L) / 1000L);
                decisionHolder[0] = new RateLimitDecision(false, safeLimit, 0, retryAfterSeconds);
                return bucket;
            }

            bucket.timestampsMillis.addLast(nowMillis);
            int remaining = Math.max(0, safeLimit - bucket.timestampsMillis.size());
            decisionHolder[0] = new RateLimitDecision(true, safeLimit, remaining, 0L);
            return bucket;
        });

        return decisionHolder[0];
    }

    public int trackedKeysCount() {
        return primaryBuckets.size() + accountBuckets.size();
    }

    private ConcurrentHashMap<String, WindowBucket> selectBucketMap(String key) {
        return (key != null && key.contains(":account:")) ? accountBuckets : primaryBuckets;
    }

    private void evictExpiredTimestamps(WindowBucket bucket, long cutoffMillis) {
        while (!bucket.timestampsMillis.isEmpty() && bucket.timestampsMillis.peekFirst() <= cutoffMillis) {
            bucket.timestampsMillis.removeFirst();
        }
    }

    private void cleanupIfNeeded(ConcurrentHashMap<String, WindowBucket> map, String incomingKey, long nowMillis) {
        boolean periodicSweep = (operationCounter.incrementAndGet() & 0xFF) == 0;
        boolean capacityReached = map.size() >= maxTrackedKeys && !map.containsKey(incomingKey);

        if (!periodicSweep && !capacityReached) {
            return;
        }

        for (Map.Entry<String, WindowBucket> entry : map.entrySet()) {
            if (entry.getValue().expiresAtMillis <= nowMillis) {
                map.computeIfPresent(entry.getKey(), (k, bucket) ->
                        bucket.expiresAtMillis <= nowMillis ? null : bucket
                );
            }
        }

        if (map.size() >= maxTrackedKeys && !map.containsKey(incomingKey)) {
            int toRemove = (map.size() - maxTrackedKeys) + 1;
            // Tira snapshot imutável dos timestamps antes de ordenar para evitar IllegalArgumentException no TimSort sob concorrência
            List<BucketSnapshot> snapshots = new ArrayList<>(map.size());
            for (Map.Entry<String, WindowBucket> entry : map.entrySet()) {
                snapshots.add(new BucketSnapshot(entry.getKey(), entry.getValue().lastAccessMillis));
            }
            snapshots.sort(Comparator.comparingLong(BucketSnapshot::lastAccessMillis));
            int limit = Math.min(toRemove, snapshots.size());
            for (int i = 0; i < limit; i++) {
                map.computeIfPresent(snapshots.get(i).key(), (k, b) -> null);
            }
        }
    }
}
