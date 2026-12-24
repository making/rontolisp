import java.util.*;
import java.util.stream.*;

public class Stat {
    public static void main(String[] args) {
        for (Locale l : new Locale[] {Locale.US, Locale.GERMANY, Locale.forLanguageTag("ar-EG")}) {
            Locale.setDefault(l);
            System.out.println(DoubleStream.of(1.5, 1234567).summaryStatistics());
            System.out.println(IntStream.of(1, 1234567).summaryStatistics());
            System.out.println(LongStream.of(1, 1234567).summaryStatistics());
            java.io.StringWriter w = new java.io.StringWriter();
            java.io.PrintWriter p = new java.io.PrintWriter(w);
            p.printf("%.2f %d", 1.5, 7);
            p.format(" %.2f", 1.5);
            p.format((Locale) null, " %.2f", 1.5);
            p.format(Locale.US, " %.2f", 1.5);
            p.flush();
            System.out.println(w);
            System.out.printf("%.2f%n", 1.5);
            System.out.println(new Formatter().format("%.2f", 1.5));
            System.out.println("%.2f".formatted(1.5));
        }
    }
}
