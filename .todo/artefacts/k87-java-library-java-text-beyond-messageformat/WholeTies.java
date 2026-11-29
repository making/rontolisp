import java.text.*;
import java.util.*;
import java.math.*;
public class WholeTies {
    public static void main(String[] a) {
        DecimalFormatSymbols us = DecimalFormatSymbols.getInstance(Locale.US);
        double[] xs = {125.0, 25.0, 250.0, 2500.0, 45.0, 1.25e10, 1.25e15, 1.25e16, 1.25e17, 1.25e18, 1.25e19, 1.25e20, 1.25e22, 12.5, 1.25, 0.125, 2.5, 6.5, 65.0, 650.0, 6.5e7, 0.5, 5.0, 50.0, 3.75, 37.5, 375.0, 1.5, 0.15, 0.015, 1.05, 10.5, 105.0, 1005.0, 100.5};
        for (String p : new String[] {"0E0", "0.0E0", "0.00E0"}) {
            for (RoundingMode m : new RoundingMode[] {RoundingMode.HALF_EVEN, RoundingMode.HALF_UP, RoundingMode.HALF_DOWN}) {
                StringBuilder line = new StringBuilder(p + " " + m + ":");
                for (double x : xs) {
                    DecimalFormat d = new DecimalFormat(p, us);
                    d.setRoundingMode(m);
                    line.append(' ').append(x).append('=').append(d.format(x));
                }
                System.out.println(line);
            }
        }
    }
}
