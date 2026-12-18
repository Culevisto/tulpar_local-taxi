package kg.tulpar.common.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Immutable monetary value in integer minor units (KGS tyiyn, 100 = 1.00 KGS).
 */
public record Money(long minorUnits, String currency) {

    public static final String CURRENCY_KGS = "KGS";
    public static final Money ZERO_KGS = new Money(0L, CURRENCY_KGS);
    private static final BigDecimal BASIS_POINTS_DIVISOR = BigDecimal.valueOf(10_000L);

    public Money {
        Objects.requireNonNull(currency, "currency must not be null");
        if (!CURRENCY_KGS.equals(currency)) {
            throw new IllegalArgumentException("Unsupported currency: " + currency);
        }
    }

    public static Money kgs(long minorUnits) {
        return new Money(minorUnits, CURRENCY_KGS);
    }

    public Money add(Money other) {
        requireSameCurrency(other);
        return new Money(Math.addExact(this.minorUnits, other.minorUnits), this.currency);
    }

    public Money subtract(Money other) {
        requireSameCurrency(other);
        return new Money(Math.subtractExact(this.minorUnits, other.minorUnits), this.currency);
    }

    public Money negate() {
        return new Money(Math.negateExact(this.minorUnits), this.currency);
    }

    /**
     * Computes basis-points percentage (e.g., 300 bps = 3.00%) using HALF_UP rounding.
     */
    public Money percentageBps(int basisPoints) {
        if (basisPoints < 0 || basisPoints > 10_000) {
            throw new IllegalArgumentException("basisPoints must be in [0, 10000]");
        }
        long computed = BigDecimal.valueOf(this.minorUnits)
                .multiply(BigDecimal.valueOf(basisPoints))
                .divide(BASIS_POINTS_DIVISOR, 0, RoundingMode.HALF_UP)
                .longValueExact();
        return new Money(computed, this.currency);
    }

    private void requireSameCurrency(Money other) {
        Objects.requireNonNull(other, "other money must not be null");
        if (!this.currency.equals(other.currency)) {
            throw new IllegalArgumentException("Currency mismatch: " + this.currency + " vs " + other.currency);
        }
    }
}
