import java.text.*;
import java.util.*;
import java.math.*;
public class Ties {
    public static void main(String[] a) {
        DecimalFormatSymbols us = DecimalFormatSymbols.getInstance(Locale.US);
        for (String p : new String[] {"0.0E0", "0.0E0%", "0E0", "0.00E0", "##0.0E0", "0.0", "0"}) {
            StringBuilder line = new StringBuilder(p + ":");
            for (double x : new double[] {1.25, 125.0, 0.125, 12.5, 1.35, 1.45, 0.25, 2.5, 3.5, 0.0125, 1.5, 15.0, 150.0, 1250.0, 0.375, 0.625, 1.125}) {
                DecimalFormat d = new DecimalFormat(p, us);
                line.append(' ').append(x).append('=').append(d.format(x));
            }
            System.out.println(line);
            line = new StringBuilder(p + " long:");
            for (long x : new long[] {125, 15, 25, 35, 1250, 12500, 45}) {
                DecimalFormat d = new DecimalFormat(p, us);
                line.append(' ').append(x).append('=').append(d.format(x));
            }
            System.out.println(line);
            line = new StringBuilder(p + " big:");
            for (String x : new String[] {"125", "1.25", "0.125", "12.5", "2.5", "3.5"}) {
                DecimalFormat d = new DecimalFormat(p, us);
                line.append(' ').append(x).append('=').append(d.format(new BigDecimal(x)));
            }
            System.out.println(line);
        }
    }
}
