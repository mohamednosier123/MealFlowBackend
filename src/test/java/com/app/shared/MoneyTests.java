package com.app.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class MoneyTests {

    private static List<BigDecimal> weights(String... values) {
        return java.util.Arrays.stream(values).map(BigDecimal::new).toList();
    }

    @Test
    void amountsAreScaledToTheCurrency() {
        assertThat(Money.egp("10").amount().toPlainString()).isEqualTo("10.00");
        assertThat(Money.egp("0.125").amount().toPlainString()).isEqualTo("0.12"); // HALF_EVEN
        assertThat(Money.egp("0.135").amount().toPlainString()).isEqualTo("0.14");
    }

    @Test
    void mixingCurrenciesIsRejected() {
        Money usd = Money.of("1", java.util.Currency.getInstance("USD"));
        assertThatThrownBy(() -> Money.egp("1").plus(usd)).isInstanceOf(DomainException.class);
    }

    @Test
    void percentageIsRoundedOnce() {
        assertThat(Money.egp("80.00").times(new BigDecimal("0.20"))).isEqualTo(Money.egp("16.00"));
    }

    @Test
    void evenSplitDistributesLeftoverMinorUnits() {
        assertThat(Money.egp("10.00").allocateEvenly(3))
                .containsExactly(Money.egp("3.34"), Money.egp("3.33"), Money.egp("3.33"));
        assertThat(Money.egp("0.01").allocateEvenly(3))
                .containsExactly(Money.egp("0.01"), Money.egp("0.00"), Money.egp("0.00"));
    }

    @Test
    void workedExampleFromFinancialModel() {
        List<BigDecimal> items = weights("80", "90", "100", "110", "120");
        assertThat(Money.egp("50.00").allocateEvenly(5)).containsOnly(Money.egp("10.00"));
        assertThat(Money.egp("100.00").allocate(items)).containsExactly(
                Money.egp("16.00"), Money.egp("18.00"), Money.egp("20.00"), Money.egp("22.00"), Money.egp("24.00"));
    }

    @Test
    void zeroWeightReceivesNothing() {
        assertThat(Money.egp("10.00").allocate(weights("1", "0", "1")))
                .containsExactly(Money.egp("5.00"), Money.egp("0.00"), Money.egp("5.00"));
    }

    @Test
    void negativeAmountsForRefundsSplitTheMagnitude() {
        assertThat(Money.egp("-10.00").allocateEvenly(3))
                .containsExactly(Money.egp("-3.34"), Money.egp("-3.33"), Money.egp("-3.33"));
    }

    @Test
    void invalidWeightsAreRejected() {
        assertThatThrownBy(() -> Money.egp("1").allocate(weights("0", "0"))).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> Money.egp("1").allocate(weights("-1", "2"))).isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> Money.egp("1").allocate(List.of())).isInstanceOf(DomainException.class);
    }

    /** Property check: for random totals and weights the parts always add up exactly. */
    @Test
    void allocationAlwaysReconcilesExactly() {
        Random random = new Random(42);
        for (int run = 0; run < 5_000; run++) {
            Money total = Money.of(BigDecimal.valueOf(random.nextInt(1_000_000), 2), Money.EGP);
            int n = 1 + random.nextInt(12);
            List<BigDecimal> w = new java.util.ArrayList<>();
            boolean anyPositive = false;
            for (int i = 0; i < n; i++) {
                int v = random.nextInt(4) == 0 ? 0 : 1 + random.nextInt(500);
                anyPositive |= v > 0;
                w.add(BigDecimal.valueOf(v, random.nextInt(3)));
            }
            if (!anyPositive) w.set(0, BigDecimal.ONE);

            List<Money> parts = total.allocate(w);

            assertThat(Money.sum(parts, Money.EGP)).isEqualTo(total);
            assertThat(parts).allSatisfy(p -> assertThat(p.isNegative()).isFalse());
        }
    }
}
