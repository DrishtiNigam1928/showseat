package com.showseat.payment;

import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Stand-in for a real payment provider (Razorpay, Stripe...). It always succeeds unless the caller
 * asks it to fail, which lets you demo and test the "payment declined" path.
 * Swap this class for a real client later; nothing else in the app needs to change.
 */
@Component
public class MockPaymentGateway {

    public record ChargeResult(boolean success, String reference, String message) {}

    public ChargeResult charge(BigDecimal amount, PaymentMethod method, boolean simulateFailure) {
        String reference = "MOCK-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
        if (simulateFailure) {
            return new ChargeResult(false, reference, "Payment declined by the (mock) bank");
        }
        return new ChargeResult(true, reference, "Charged " + amount + " via " + method);
    }
}
