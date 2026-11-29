package com.showseat.payment;

public enum PaymentStatus {
    SUCCESS,
    FAILED,
    /** Money was taken but the hold had already ended, so the charge is returned. */
    REFUNDED
}
