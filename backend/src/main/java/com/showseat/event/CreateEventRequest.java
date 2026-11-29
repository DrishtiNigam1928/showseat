package com.showseat.event;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;

/** Creating an event also generates its seat grid (rows A, B, C... x seats 1..N). */
public record CreateEventRequest(
        @NotBlank @Size(max = 150) String name,
        @Size(max = 1000) String description,
        @NotBlank @Size(max = 150) String venue,
        @NotNull @Future Instant startsAt,
        @Min(1) @Max(26) int rows,
        @Min(1) @Max(30) int seatsPerRow,
        @NotNull @DecimalMin("0.00") @Digits(integer = 8, fraction = 2) BigDecimal price,
        @Min(0) Integer vipRows,
        @DecimalMin("0.00") @Digits(integer = 8, fraction = 2) BigDecimal vipPrice) {
}
