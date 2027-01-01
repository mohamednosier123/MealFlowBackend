package com.app.shared;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Currency;
import java.util.List;
import java.util.Objects;

/**
 * Immutable money amount. Always BigDecimal, always scaled to the currency's minor unit (EGP: 2 decimals).
 * Rounding policy for every operation that can produce extra digits: HALF_EVEN.
 * Mixing currencies is a domain error, never an implicit conversion.
 */
public record Money(BigDecimal amount, Currency currency) implements Comparable<Money> {

    public static final RoundingMode ROUNDING = RoundingMode.HALF_EVEN;
    public static final Currency EGP = Currency.getInstance("EGP");

    public Money {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        int scale = currency.getDefaultFractionDigits();
        if (scale < 0) throw new DomainException("Currency without minor unit is not supported: " + currency);
        amount = amount.setScale(scale, ROUNDING);
    }

    public static Money of(String amount, Currency currency) { return new Money(new BigDecimal(amount), currency); }
    public static Money of(BigDecimal amount, Currency currency) { return new Money(amount, currency); }
    public static Money egp(String amount) { return of(amount, EGP); }
    public static Money zero(Currency currency) { return new Money(BigDecimal.ZERO, currency); }

    /**
     * An amount typed by a person, checked before it is rounded: pounds and piastres only. Rejecting 0.001 with "must be
     * more than zero" is not true - it is more than zero - so an amount with more decimals than the currency has says
     * exactly that, and the person knows what to fix.
     */
    public static BigDecimal typed(BigDecimal amount, String what) {
        if (amount == null) throw new DomainException("AMOUNT_REQUIRED: " + what + " is required");
        if (amount.signum() < 0) throw new DomainException("AMOUNT_NEGATIVE: " + what + " cannot be negative");
        if (amount.stripTrailingZeros().scale() > EGP.getDefaultFractionDigits())
            throw new DomainException("AMOUNT_DECIMALS_INVALID: " + what + " has more than two decimals; money is pounds and piastres");
        return amount.setScale(EGP.getDefaultFractionDigits(), ROUNDING);
    }

    public Money plus(Money other) { requireSame(other); return new Money(amount.add(other.amount), currency); }
    public Money minus(Money other) { requireSame(other); return new Money(amount.subtract(other.amount), currency); }
    public Money negate() { return new Money(amount.negate(), currency); }

    /** Multiplies by a factor (for example 0.20 for a 20% subsidy) and rounds once, HALF_EVEN. */
    public Money times(BigDecimal factor) { return new Money(amount.multiply(factor), currency); }

    public Money min(Money other) { requireSame(other); return compareTo(other) <= 0 ? this : other; }
    public Money max(Money other) { requireSame(other); return compareTo(other) >= 0 ? this : other; }

    public boolean isZero() { return amount.signum() == 0; }
    public boolean isNegative() { return amount.signum() < 0; }
    public boolean isPositive() { return amount.signum() > 0; }

    @Override
    public int compareTo(Money other) { requireSame(other); return amount.compareTo(other.amount); }

    /** Sum of a list; the currency is needed so an empty list is well defined. */
    public static Money sum(List<Money> values, Currency currency) {
        Money total = zero(currency);
        for (Money m : values) total = total.plus(m);
        return total;
    }

    /**
     * Splits this amount in proportion to the weights using the largest remainder method.
     * Guarantees: the parts add up to exactly this amount, each part is a whole number of minor units,
     * and equal weights differ by at most one minor unit. Leftover minor units go to the largest fractional
     * remainders, ties to the lowest index, so the result is deterministic and reproducible for audits.
     * Zero weights receive nothing. Works for negative amounts (refunds) by splitting the magnitude.
     */
    public List<Money> allocate(List<BigDecimal> weights) {
        if (weights == null || weights.isEmpty()) throw new DomainException("At least one weight is required");
        BigDecimal weightSum = BigDecimal.ZERO;
        for (BigDecimal w : weights) {
            if (w == null || w.signum() < 0) throw new DomainException("Weights must be non-negative");
            weightSum = weightSum.add(w);
        }
        if (weightSum.signum() == 0) throw new DomainException("At least one weight must be positive");

        int scale = currency.getDefaultFractionDigits();
        BigInteger totalUnits = amount.movePointRight(scale).toBigIntegerExact().abs();
        BigDecimal total = new BigDecimal(totalUnits);

        int n = weights.size();
        BigInteger[] floors = new BigInteger[n];
        BigDecimal[] remainders = new BigDecimal[n];
        BigInteger assigned = BigInteger.ZERO;
        for (int i = 0; i < n; i++) {
            BigDecimal numerator = total.multiply(weights.get(i));
            floors[i] = numerator.divideToIntegralValue(weightSum).toBigInteger();
            remainders[i] = numerator.remainder(weightSum);
            assigned = assigned.add(floors[i]);
        }
        int leftover = totalUnits.subtract(assigned).intValueExact();

        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < n; i++) if (weights.get(i).signum() > 0) order.add(i);
        order.sort(Comparator.<Integer, BigDecimal>comparing(i -> remainders[i]).reversed().thenComparing(i -> i));
        for (int k = 0; k < leftover; k++) {
            int i = order.get(k);
            floors[i] = floors[i].add(BigInteger.ONE);
        }

        boolean negative = amount.signum() < 0;
        List<Money> parts = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            BigDecimal part = new BigDecimal(floors[i]).movePointLeft(scale);
            parts.add(new Money(negative ? part.negate() : part, currency));
        }
        return Collections.unmodifiableList(parts);
    }

    /** Equal split into n parts. */
    public List<Money> allocateEvenly(int parts) {
        if (parts < 1) throw new DomainException("At least one part is required");
        return allocate(Collections.nCopies(parts, BigDecimal.ONE));
    }

    private void requireSame(Money other) {
        if (!currency.equals(other.currency)) {
            throw new DomainException("Currency mismatch: " + currency + " vs " + other.currency);
        }
    }

    @Override
    public String toString() { return amount.toPlainString() + " " + currency.getCurrencyCode(); }
}
