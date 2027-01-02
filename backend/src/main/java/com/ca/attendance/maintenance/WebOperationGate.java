package com.ca.attendance.maintenance;

import com.ca.attendance.common.ApiException;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

@Component
@Profile("web")
public final class WebOperationGate {
    private final ReentrantReadWriteLock barrier = new ReentrantReadWriteLock(true);
    private final AtomicLong longestWait = new AtomicLong();
    private final AtomicLong timeouts = new AtomicLong();
    private volatile boolean restoring;

    public Lock enter(boolean read) {
        if (!read && restoring) throw unavailable("正在恢复备份，请稍后重试");
        Lock lock = read ? barrier.readLock() : barrier.writeLock();
        long start = System.nanoTime();
        try {
            if (lock.tryLock(10, TimeUnit.SECONDS)) return lock;
            timeouts.incrementAndGet();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } finally {
            longestWait.accumulateAndGet(System.nanoTime() - start, Math::max);
        }
        throw unavailable("服务繁忙，请稍后核实操作结果");
    }

    public void restoring(boolean value) {
        if (!barrier.isWriteLockedByCurrentThread()) throw new IllegalStateException("恢复必须持有独占锁");
        restoring = value;
    }

    public Stats stats() {
        return new Stats(barrier.getQueueLength(), TimeUnit.NANOSECONDS.toMillis(longestWait.get()), timeouts.get());
    }

    public static ApiException unavailable(String message) {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, message);
    }

    public record Stats(int queued, long longestWaitMillis, long timeouts) {}
}
