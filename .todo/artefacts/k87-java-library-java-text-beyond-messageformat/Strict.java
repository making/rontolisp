import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.ParsePosition;
import java.util.Locale;

// What a strict DecimalFormat (setStrict, JDK 23) reads of a text, beside the lenient
// reading: the library refuses strict reading by name, and this probe records why --
// its rules of grouping and of the whole text are many and not yet worked out.
public class Strict {
    public static void main(String[] args) {
        DecimalFormatSymbols us = DecimalFormatSymbols.getInstance(Locale.US);
        for (String p : new String[] {"#,##0.###", "0", "0%", "#,##0.00;(#,##0.00)"}) {
            DecimalFormat d = new DecimalFormat(p, us);
            d.setStrict(true);
            for (String t : new String[] {"1234", "1,234", "1,2,3,4", "12,34", ",123", "1,", "1,,2", "1.2.3", "1  ",
                "1x", "000123", "1E+3", "1E3", "50%", "50", "(1)", "(1", "1)", "-1"}) {
                ParsePosition pos = new ParsePosition(0);
                Number n = d.parse(t, pos);
                System.out.println(p + " \"" + t + "\" " + n + "@" + pos.getIndex() + "/" + pos.getErrorIndex());
            }
        }
    }
}
