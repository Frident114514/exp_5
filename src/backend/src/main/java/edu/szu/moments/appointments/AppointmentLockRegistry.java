package edu.szu.moments.appointments;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.stereotype.Component;

/** Single-instance serialization; database row locks still cover multi-instance deployments. */
@Component
public class AppointmentLockRegistry {
    private final ConcurrentHashMap<Long, ReentrantLock> locks = new ConcurrentHashMap<>();

    public ReentrantLock lock(long appointmentId) {
        return locks.computeIfAbsent(appointmentId, ignored -> new ReentrantLock());
    }

    public void unlock(long appointmentId, ReentrantLock lock) {
        lock.unlock();
        if (!lock.hasQueuedThreads()) locks.remove(appointmentId, lock);
    }
}