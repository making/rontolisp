import java.text.*;
import java.util.*;

public class Nan {
    public static void main(String[] args) {
        for (String text : new String[] {"NaN", "\u221e", "-\u221e", "nan", "NaN5", "\u221e5", "1E3", "1e3"}) {
            for (String pattern : new String[] {"yyyy", "d", "HHmm"}) {
                SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
                f.setTimeZone(TimeZone.getTimeZone("UTC"));
                ParsePosition pos = new ParsePosition(0);
                Date date = f.parse(text, pos);
                System.out.println("[" + pattern + "] [" + text + "] = " + (date == null ? "null" : date.getTime()) + " @" + pos.getIndex() + "/" + pos.getErrorIndex());
            }
        }
    }
}
