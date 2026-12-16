package edu.szu.moments.appointments;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 截止后关闭待审核申请；请求路径同时会兜底执行，避免任务延迟影响页面。 */
@Component
class AppointmentExpiryScheduler {
    private static final Logger log = LoggerFactory.getLogger(AppointmentExpiryScheduler.class);
    private final AppointmentService appointments;

    AppointmentExpiryScheduler(AppointmentService appointments) {
        this.appointments = appointments;
    }

    @Scheduled(fixedDelayString = "${moments.reservations.expiry-scan-ms:60000}",
        initialDelayString = "${moments.reservations.expiry-initial-delay-ms:60000}")
    public void closeExpiredPending() {
        int closed = appointments.closeExpiredPendingApplications();
        if (closed > 0) log.info("Closed {} expired pending appointment registrations", closed);
    }
}
