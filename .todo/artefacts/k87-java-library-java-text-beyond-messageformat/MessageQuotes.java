import java.text.*;
import java.util.*;

// How a message writes back the braces of a style it holds: a date format's, a decimal
// format's and a choice format's pattern, every text of up to five of { } ' a.
public class MessageQuotes {
    public static void main(String[] args) {
        String letters = "{}'y";
        for (int length = 1; length <= 5; length++) {
            int count = 1;
            for (int i = 0; i < length; i++) {
                count *= letters.length();
            }
            for (int n = 0; n < count; n++) {
                StringBuilder text = new StringBuilder();
                for (int i = 0, k = n; i < length; i++, k /= letters.length()) {
                    text.append(letters.charAt(k % letters.length()));
                }
                String pattern = text.toString();
                MessageFormat m = new MessageFormat("{0}", Locale.US);
                StringBuilder line = new StringBuilder("[" + pattern + "]");
                try {
                    m.setFormat(0, new SimpleDateFormat(pattern, Locale.US));
                    String back = m.toPattern();
                    line.append(' ').append(back, 8, back.length() - 1);
                }
                catch (IllegalArgumentException e) {
                    line.append(" none");
                }
                try {
                    DecimalFormat d = new DecimalFormat(pattern.replace('y', 'x') + "0", DecimalFormatSymbols.getInstance(Locale.US));
                    m.setFormat(0, d);
                    String back = m.toPattern();
                    line.append(" # ").append(d.toPattern()).append(" -> ").append(back, 10, back.length() - 1);
                }
                catch (IllegalArgumentException e) {
                    line.append(" # none");
                }
                System.out.println(line);
            }
        }
    }
}
