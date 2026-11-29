package com.showseat.support;

import com.showseat.auth.TokenRevocationStore;
import com.showseat.booking.SeatHoldStore;
import java.time.Clock;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Swaps the real Redis hold store and the system clock for controllable test versions. */
@TestConfiguration
public class TestInfra {

    @Bean
    public MutableClock testClock() {
        return new MutableClock();
    }

    @Bean
    @Primary
    public Clock primaryTestClock(MutableClock testClock) {
        return testClock;
    }

    @Bean
    public SwitchableSeatHoldStore switchableSeatHoldStore() {
        return new SwitchableSeatHoldStore();
    }

    @Bean
    @Primary
    public TokenRevocationStore inMemoryRevocationStore() {
        return new InMemoryTokenRevocationStore();
    }

    @Bean
    @Primary
    public SeatHoldStore primaryHoldStore(SwitchableSeatHoldStore store) {
        return store;
    }
}
