import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import java.util.Random;

// Which digits of a double a DecimalFormat writes: with room for every digit (twenty
// significant, scientific) and DOWN, so that nothing is rounded, they are compared with
// the shortest digits that read back as the double (Double.toString) and with its exact
// value; counted by binary exponent, with the first few that differ shown.
public class Digits {
    public static void main(String[] args) {
        DecimalFormat d = new DecimalFormat("0.###################E0", DecimalFormatSymbols.getInstance(Locale.US));
        d.setRoundingMode(RoundingMode.DOWN);
        Random r = new Random(871);
        int[] differ = new int[2048];
        int[] total = new int[2048];
        int shown = 0;
        for (int i = 0; i < 2000000; i++) {
            long bits = r.nextLong() & 0x7FFFFFFFFFFFFFFFL;
            if (i % 2 == 0) {
                // every binary exponent equally
                bits = ((long) r.nextInt(2047) << 52) | (r.nextLong() & 0xFFFFFFFFFFFFFL);
            }
            double x = Double.longBitsToDouble(bits);
            if (Double.isNaN(x) || Double.isInfinite(x) || x == 0) {
                continue;
            }
            int e = (int) (bits >>> 52);
            String written = d.format(x);
            BigDecimal shortest = new BigDecimal(Double.toString(x)).stripTrailingZeros();
            BigDecimal mine = new BigDecimal(written).stripTrailingZeros();
            total[e]++;
            if (mine.compareTo(shortest) != 0) {
                differ[e]++;
                if (shown++ < 40) {
                    System.out.println("differ " + Double.toString(x) + " written " + written + " exact "
                            + new BigDecimal(x).round(new java.math.MathContext(25)).toString());
                }
            }
        }
        StringBuilder line = new StringBuilder();
        for (int e = 0; e < 2048; e++) {
            if (differ[e] > 0) {
                line.append(" 2^").append(e - 1023).append(':').append(differ[e]).append('/').append(total[e]);
            }
        }
        System.out.println("differing by exponent:" + line);
        // the integers 2^53 .. 2^63 and just above
        StringBuilder ints = new StringBuilder();
        for (int p = 50; p <= 66; p++) {
            for (int k = 0; k < 3; k++) {
                double x = Math.scalb(1.0 + k / 7.0, p);
                ints.append(p).append('/').append(k).append(' ').append(Double.toString(x)).append(' ')
                    .append(d.format(x)).append(' ').append(new BigDecimal(x).toPlainString()).append('\n');
            }
        }
        System.out.print(ints);
    }
}
