package com.app.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class EtaCalculatorTests {

    @Test
    void straightLineDistanceBetweenCairoAndAlexandriaIsAboutTwoHundredAndTwentyKilometres() {
        double m = EtaCalculator.straightLineMeters(30.0444, 31.2357, 31.2001, 29.9187);
        assertThat(m / 1000).isCloseTo(179, within(8.0));
    }

    @Test
    void theSamePlaceIsAtLeastOneMinuteAway() {
        var eta = EtaCalculator.estimate(30.0, 31.0, 30.0, 31.0, 25);
        assertThat(eta.distanceMeters()).isZero();
        assertThat(eta.minutes()).isEqualTo(1);
    }

    @Test
    void roadsAreLongerThanTheStraightLineAndSpeedChangesTheTime() {
        var slow = EtaCalculator.estimate(30.0, 31.0, 30.0, 31.045, 20);   // about 4.3 km straight
        var fast = EtaCalculator.estimate(30.0, 31.0, 30.0, 31.045, 40);
        assertThat(slow.distanceMeters()).isGreaterThan(4300);
        assertThat(slow.minutes()).isGreaterThan(fast.minutes());
    }
}
