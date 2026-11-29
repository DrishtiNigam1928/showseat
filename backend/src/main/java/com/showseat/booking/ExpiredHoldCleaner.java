package com.showseat.booking;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Scheduled cleanup: every few seconds, release holds whose 5 minutes are up. */
@Component
@ConditionalOnProperty(prefix = "app.booking", name = "cleanup-enabled", havingValue = "true")
public class ExpiredHoldCleaner {

    private final HoldExpiryService expiry;

    public ExpiredHoldCleaner(HoldExpiryService expiry) {
        this.expiry = expiry;
    }

    @Scheduled(fixedDelayString = "${app.booking.cleanup-interval-ms:10000}")
    public void run() {
        expiry.releaseExpiredHolds();
    }
}
