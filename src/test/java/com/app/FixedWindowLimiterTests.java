package com.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.app.shared.web.FixedWindowLimiter;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class FixedWindowLimiterTests {

    @Test
    void blocksAfterTheLimitAndReopensWithTheNextWindow() {
        AtomicLong now = new AtomicLong(1_000);
        FixedWindowLimiter l = new FixedWindowLimiter(3, now::get);
        assertThat(l.tryAcquire("a")).isZero();
        assertThat(l.tryAcquire("a")).isZero();
        assertThat(l.tryAcquire("a")).isZero();
        assertThat(l.tryAcquire("a")).isPositive();
        assertThat(l.tryAcquire("b")).isZero();           // another client is unaffected
        now.addAndGet(60_000);
        assertThat(l.tryAcquire("a")).isZero();
    }

    @Test
    void zeroLimitSwitchesItOff() {
        FixedWindowLimiter l = new FixedWindowLimiter(0, () -> 0);
        for (int i = 0; i < 1000; i++) assertThat(l.tryAcquire("x")).isZero();
    }
}
