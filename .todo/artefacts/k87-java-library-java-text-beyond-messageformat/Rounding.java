import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import java.util.Random;

// How a DecimalFormat rounds, in each of the eight modes: which digits of a double it
// rounds (the shortest that read back as it, or its exact binary value), how a tie in
// them is decided, a long, a BigDecimal, a BigInteger, and what UNNECESSARY refuses.
public class Rounding {
    static DecimalFormatSymbols us = DecimalFormatSymbols.getInstance(Locale.US);

    static String row(String pattern, Object v) {
        StringBuilder line = new StringBuilder(pattern + " " + (v instanceof Double ? "d" : v instanceof Long ? "l"
                : v instanceof BigDecimal ? "D" : v instanceof BigInteger ? "I" : v.getClass().getSimpleName()) + v + ":");
        for (RoundingMode m : RoundingMode.values()) {
            DecimalFormat d = new DecimalFormat(pattern, us);
            d.setRoundingMode(m);
            try {
                line.append(' ').append(d.format(v));
            } catch (ArithmeticException e) {
                line.append(" !").append(e.getMessage());
            }
        }
        return line.toString();
    }

    public static void main(String[] args) {
        String[] patterns = {"0", "0.0", "0.00", "0.000", "#,##0.###", "0.###E0", "##0.##E0", "0.0#"};
        Object[] values = {0.1, 0.2, 0.3, 0.7, 0.9, 1.1, 2.675, 1.005, 1.015, 1.025, 1.035, 1.045, 0.125, 0.135, 0.145,
            0.155, 0.165, 0.175, 0.185, 0.195, 0.5, 1.5, 2.5, -0.5, -1.5, -2.5, 0.05, 0.15, 0.25, 0.35, 0.45, 0.55, 1e-5,
            -1e-5, 0.0004999, 0.0005, 0.0005001, 123456.789, 9.995, 9.9995, 99.5, 999.5, 0.95, 0.995, -0.0, 1e16,
            1.2345678901234567e17, 9.007199254740993e15, 1e300, 4.9e-324, 1.7976931348623157e308, 3.0e-5, 1e22, 1e23,
            2e23, 5e-1, 0.049999999999999996, 0.04999999999999999, 2.5e-3, 7.5e-3, 1.25e-3, 1.375, 1.625, 8.125e-1,
            0L, 5L, 15L, 25L, -15L, 1234L, Long.MAX_VALUE, Long.MIN_VALUE, new BigDecimal("0.125"), new BigDecimal("0.135"),
            new BigDecimal("-0.0005"), new BigDecimal("1E+3"), new BigDecimal("2.5"), new BigDecimal("12.3456789012345678901234567890"),
            new BigDecimal("-0"), new BigDecimal("0.000"), new BigInteger("25"), new BigInteger("-12345678901234567890123"),
            1.0f, 0.1f, 2.5f, 1.0E-45f, 3.4028235E38f, (short) 7, (byte) -3, 42, new java.util.concurrent.atomic.AtomicLong(1234567)};
        for (String p : patterns) {
            for (Object v : values) {
                System.out.println(row(p, v));
            }
        }
        // seeded doubles at a few places, half even and half up
        Random r = new Random(87);
        for (int i = 0; i < 400; i++) {
            double x = switch (i % 4) {
                case 0 -> r.nextInt(100000) / 1000.0 + 0.0005;
                case 1 -> r.nextInt(20000) / 8.0;
                case 2 -> r.nextDouble() * Double.parseDouble("1e" + (r.nextInt(30) - 15));
                default -> Double.longBitsToDouble(r.nextLong() & 0x7FFFFFFFFFFFFFFFL);
            };
            if (Double.isNaN(x)) {
                continue;
            }
            System.out.println(row("0.00", x));
            System.out.println(row("0.0000", x));
            System.out.println(row("0.00E0", x));
        }
    }
}
