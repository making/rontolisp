import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

// Every pattern of up to four characters over # 0 , . E ; x % ' - and of five over
// # 0 , . E ; : what each makes of a DecimalFormat (US symbols), the pattern written back
// and how 0, 1.5 and -1234.5 are written; or the refusal's words.
public class Grammar {
    static final char[] WIDE = {'#', '0', ',', '.', 'E', ';', 'x', '%', '\'', '-'};

    static final char[] NARROW = {'#', '0', ',', '.', 'E', ';'};

    static DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.US);

    static void show(String p) {
        DecimalFormat d;
        try {
            d = new DecimalFormat(p, symbols);
        } catch (IllegalArgumentException e) {
            System.out.println(p + " ! " + e.getMessage());
            return;
        }
        System.out.println(p + " -> " + d.toPattern() + " [" + d.getPositivePrefix() + "|" + d.getPositiveSuffix() + "|"
                + d.getNegativePrefix() + "|" + d.getNegativeSuffix() + "] x" + d.getMultiplier() + " g"
                + (d.isGroupingUsed() ? d.getGroupingSize() : -1 - d.getGroupingSize()) + " i"
                + d.getMinimumIntegerDigits() + "." + d.getMaximumIntegerDigits() + " f" + d.getMinimumFractionDigits()
                + "." + d.getMaximumFractionDigits() + (d.isDecimalSeparatorAlwaysShown() ? " p" : "") + " = "
                + d.format(0L) + " " + d.format(1.5) + " " + d.format(-1234.5));
    }

    static void all(char[] alphabet, int length, StringBuilder prefix) {
        if (prefix.length() == length) {
            show(prefix.toString());
            return;
        }
        for (char c : alphabet) {
            prefix.append(c);
            all(alphabet, length, prefix);
            prefix.setLength(prefix.length() - 1);
        }
    }

    public static void main(String[] args) {
        for (int n = 0; n <= 4; n++) {
            all(WIDE, n, new StringBuilder());
        }
        all(NARROW, 5, new StringBuilder());
    }
}
