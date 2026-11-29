package com.showseat.booking;

import com.showseat.payment.PaymentMethod;
import jakarta.validation.constraints.NotNull;

public record PayRequest(@NotNull PaymentMethod method, boolean simulateFailure) {
}
