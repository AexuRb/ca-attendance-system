package com.ca.attendance.config;

import com.zaxxer.hikari.metrics.IMetricsTracker;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

@Component
@Profile("web")
public final class WebPoolMetrics implements IMetricsTracker {
    private final AtomicLong longestWait = new AtomicLong();
    private final LongAdder count = new LongAdder();
    private final LongAdder timeouts = new LongAdder();

    @Override public void recordConnectionAcquiredNanos(long nanos) {
        count.increment();
        longestWait.accumulateAndGet(nanos, Math::max);
    }

    @Override public void recordConnectionTimeout() {
        timeouts.increment();
    }

    public Snapshot snapshot() {
        return new Snapshot(count.sum(), TimeUnit.NANOSECONDS.toMicros(longestWait.get()), timeouts.sum());
    }
    public record Snapshot(long acquired, long longestWaitMicros, long timeouts) {}
}
