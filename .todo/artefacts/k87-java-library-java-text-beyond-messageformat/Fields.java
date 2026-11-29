import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.FieldPosition;
import java.text.NumberFormat;
import java.util.Locale;

// Where a DecimalFormat's FieldPosition says a field begins and ends, by the field's
// number and by its attribute, in a buffer that already holds text; the attributes' names.
public class Fields {
    static final NumberFormat.Field[] FIELDS = {NumberFormat.Field.INTEGER, NumberFormat.Field.FRACTION,
        NumberFormat.Field.EXPONENT, NumberFormat.Field.DECIMAL_SEPARATOR, NumberFormat.Field.SIGN,
        NumberFormat.Field.GROUPING_SEPARATOR, NumberFormat.Field.EXPONENT_SYMBOL, NumberFormat.Field.PERCENT,
        NumberFormat.Field.PERMILLE, NumberFormat.Field.CURRENCY, NumberFormat.Field.EXPONENT_SIGN,
        NumberFormat.Field.PREFIX, NumberFormat.Field.SUFFIX};

    public static void main(String[] args) {
        for (NumberFormat.Field f : FIELDS) {
            System.out.println(f + " hash-is-identity " + (f.hashCode() == System.identityHashCode(f)));
        }
        System.out.println(NumberFormat.INTEGER_FIELD + " " + NumberFormat.FRACTION_FIELD);
        DecimalFormatSymbols us = DecimalFormatSymbols.getInstance(Locale.US);
        String[] patterns = {"#,##0.###", "0.00", "#", "0.###E0", "00.0E00", "0%", "¤#,##0.00;(¤#,##0.00)", "x0.0y",
            "0.0‰", "#,##0.###;-#,##0.###%"};
        Object[] values = {1234567.891, -0.5, 0L, -12L, Double.NaN, Double.NEGATIVE_INFINITY, new BigDecimal("-1234.5")};
        for (String p : patterns) {
            DecimalFormat d = new DecimalFormat(p, us);
            for (Object v : values) {
                StringBuilder line = new StringBuilder(p + " " + v + " ->");
                for (int field = -1; field <= 2; field++) {
                    FieldPosition pos = new FieldPosition(field);
                    StringBuffer buf = new StringBuffer("ab");
                    d.format(v, buf, pos);
                    line.append(' ').append(field).append(':').append(buf).append('@').append(pos.getBeginIndex())
                        .append('-').append(pos.getEndIndex());
                }
                for (NumberFormat.Field f : FIELDS) {
                    FieldPosition pos = new FieldPosition(f);
                    StringBuffer buf = new StringBuffer("ab");
                    d.format(v, buf, pos);
                    if (pos.getBeginIndex() != 0 || pos.getEndIndex() != 0) {
                        line.append(' ').append(f.toString().replace("java.text.NumberFormat$Field", "")).append('@')
                            .append(pos.getBeginIndex()).append('-').append(pos.getEndIndex());
                    }
                }
                // the attribute and a number together
                FieldPosition both = new FieldPosition(NumberFormat.Field.FRACTION, NumberFormat.INTEGER_FIELD);
                d.format(v, new StringBuffer(), both);
                line.append(" both@").append(both.getBeginIndex()).append('-').append(both.getEndIndex());
                System.out.println(line);
            }
        }
        // a position used twice keeps the first? begins where?
        FieldPosition again = new FieldPosition(NumberFormat.INTEGER_FIELD);
        again.setBeginIndex(7);
        again.setEndIndex(9);
        new DecimalFormat("0.0", us).format(5.5, new StringBuffer(), again);
        System.out.println("again " + again.getBeginIndex() + "-" + again.getEndIndex());
    }
}
