import java.math.BigDecimal;
import java.math.BigInteger;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

// What a pattern makes of a DecimalFormat (US symbols): the settings it reads, the
// pattern written back, and a few numbers written; or the refusal, its class and words.
public class Patterns {
    static String s(String text) {
        if (text == null) {
            return "null";
        }
        StringBuilder out = new StringBuilder("\"");
        for (char ch : text.toCharArray()) {
            out.append(ch < 0x20 || ch > 0x7e ? String.format("\\u%04X", (int) ch) : String.valueOf(ch));
        }
        return out.append('"').toString();
    }

    static final Object[] VALUES = {0L, 1L, -1L, 12L, 1234L, -1234567L, 0.0, -0.0, 0.5, 1.25, -12.345, 1234.5678,
        0.000123, 98765.4321, 1.0E10, 1.0E-10, Double.NaN, Double.NEGATIVE_INFINITY, new BigDecimal("-0.0050"),
        new BigInteger("12345678901234567890")};

    public static void main(String[] args) {
        String[] patterns = {"", "#", "0", "#,##0.###", "#,##0.00", "0.00", "#.##", "000", "#,#00.0#", "##,##,##0",
            "#,###,##0.0", ",##0", "#,", "#,##0,", "0.0,0", "#,##0.###;(#,##0.###)", "0;-0", "0;0", "0;(0)", "0;a0b",
            "0;a#,##0.00b", "+0;-0", "'#'0", "'#'#'#'", "0'%'", "0%", "0‰", "%0", "‰#", "0%%", "0%‰",
            "¤#,##0.00", "¤¤#,##0.00", "#¤", "'¤'0", "0.00¤;(0.00¤)", "0.###E0",
            "00.###E0", "##0.#####E0", "0.0E00", "#E0", "0E0", "0.E0", "#.#E0", "##0E0", "###0.0E0", "0.0E0%",
            "0.0E-0", "0.0E+0", "0E", "E0", "0.0E0.0", "#,##0.0E0", "0.0E0;-0.0E0", "a''b0", "''0", "'a'0'b'", "'0'0",
            "0'", "'", "''", "x", "-0", "0-", "0.0.0", "0#", "#0#", "0.#0", "0.0#0", "#.", "0.", ".0", ".", ".#",
            "#.0", ";0", "0;", "0;;0", "0;0;0", "0 0", " 0 ", "0\t", "#,##,###", "#,###,", "0,,0", ",", "0,0,0",
            "¤0", "0E0E0", "0;0E0", "#0.0;0", "0.0;#", "0.0#;0.0#", "1", "0.1", "#0,0", "##%;##%"};
        DecimalFormatSymbols us = DecimalFormatSymbols.getInstance(Locale.US);
        for (String p : patterns) {
            DecimalFormat d;
            try {
                d = new DecimalFormat(p, us);
            } catch (Exception e) {
                System.out.println(s(p) + " ! " + e.getClass().getName() + ": " + s(e.getMessage()));
                continue;
            }
            StringBuilder line = new StringBuilder(s(p) + " -> " + s(d.toPattern()));
            line.append(" +").append(s(d.getPositivePrefix())).append('/').append(s(d.getPositiveSuffix()))
                .append(" -").append(s(d.getNegativePrefix())).append('/').append(s(d.getNegativeSuffix()))
                .append(" x").append(d.getMultiplier()).append(" g").append(d.isGroupingUsed() ? d.getGroupingSize() : -d.getGroupingSize() - 1)
                .append(" i").append(d.getMinimumIntegerDigits()).append("..").append(d.getMaximumIntegerDigits())
                .append(" f").append(d.getMinimumFractionDigits()).append("..").append(d.getMaximumFractionDigits())
                .append(d.isDecimalSeparatorAlwaysShown() ? " point" : "");
            System.out.println(line);
            StringBuilder out = new StringBuilder("   ");
            for (Object v : VALUES) {
                try {
                    out.append(s(d.format(v))).append(' ');
                } catch (Exception e) {
                    out.append("!").append(e.getClass().getSimpleName()).append(' ');
                }
            }
            System.out.println(out);
        }
    }
}
