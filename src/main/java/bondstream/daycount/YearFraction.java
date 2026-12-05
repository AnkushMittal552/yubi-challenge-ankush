package bondstream.daycount;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;

/**
 * An exact year fraction num/den with long arithmetic (overflow-checked).
 * Every day count used here is a ratio of integer day counts, so it can be
 * represented exactly. Doubles appear only when we discount.
 */
public record YearFraction(long num, long den) implements Comparable<YearFraction> {
    public static final YearFraction ZERO = new YearFraction(0, 1);

    public YearFraction {
        if (den == 0) throw new ArithmeticException("zero denominator");
        if (den < 0) {
            num = Math.negateExact(num);
            den = Math.negateExact(den);
        }
        long g = gcd(Math.abs(num), den);
        if (g > 1) {
            num /= g;
            den /= g;
        }
    }

    public static YearFraction of(long num, long den) { return new YearFraction(num, den); }
    public static YearFraction whole(long n) { return new YearFraction(n, 1); }

    public YearFraction plus(YearFraction o) {
        long g = gcd(den, o.den);
        long l = Math.multiplyExact(den / g, o.den);
        return new YearFraction(Math.addExact(Math.multiplyExact(num, l / den), Math.multiplyExact(o.num, l / o.den)), l);
    }

    public YearFraction minus(YearFraction o) { return plus(o.negate()); }
    public YearFraction negate() { return new YearFraction(Math.negateExact(num), den); }
    public YearFraction times(long k) { return new YearFraction(Math.multiplyExact(num, k), den); }
    public boolean isZero() { return num == 0; }
    public double value() { return (double) num / (double) den; }

    public BigDecimal toBigDecimal() {
        return BigDecimal.valueOf(num).divide(BigDecimal.valueOf(den), MathContext.DECIMAL128);
    }

    @Override public int compareTo(YearFraction o) {
        return BigInteger.valueOf(num).multiply(BigInteger.valueOf(o.den))
                .compareTo(BigInteger.valueOf(o.num).multiply(BigInteger.valueOf(den)));
    }

    static long gcd(long a, long b) {
        while (b != 0) {
            long t = a % b;
            a = b;
            b = t;
        }
        return a == 0 ? 1 : a;
    }

    @Override public String toString() { return num + "/" + den; }
}
