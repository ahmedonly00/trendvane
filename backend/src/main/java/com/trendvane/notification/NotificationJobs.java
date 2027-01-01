package com.trendvane.notification;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Delivers new notifications every 10 s. No lock needed: each run claims its own rows (SKIP LOCKED). */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "trendvane.notifications.jobs-enabled", havingValue = "true", matchIfMissing = true)
class NotificationJobs {

    private final NotificationDelivery delivery;

    NotificationJobs(NotificationDelivery delivery) {
        this.delivery = delivery;
    }

    @Scheduled(fixedDelay = 10_000, initialDelay = 15_000)
    void deliver() {
        while (delivery.deliverPending() == NotificationDelivery.BATCH) {
            // a full batch means more may be waiting
        }
    }
}
