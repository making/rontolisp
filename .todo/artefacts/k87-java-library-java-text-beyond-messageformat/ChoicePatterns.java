import java.text.*;
public class ChoicePatterns {
    public static void main(String[] a) {
        for (String p : new String[] {"0#a|b|1#c", "0#a|b", "b|0#a", "0#a|NaN#b", "NaN#a|0#b", "0#a|∞#b|∞#c", "0≤a|0<b", "0<a|0≤b", "0#a|0<b|1#c", "'1'#a", "'#'#a", "1'#'#a", "1#'a'|2#b", "1#a'b|2#c", "-∞#a", "- ∞#a", "+∞#a", "∞ #a", "1 2#a", "1_0#a", "1d#a", "1f#a", "0x1p3#a", "Infinity#a", "-Infinity#a", "  #a", "1.5E#a", "0#a|1#a"}) {
            try {
                ChoiceFormat f = new ChoiceFormat(p);
                StringBuilder lim = new StringBuilder();
                for (double d : f.getLimits()) lim.append(d).append(',');
                StringBuilder fm = new StringBuilder();
                for (Object o : f.getFormats()) fm.append('"').append(o).append("\",");
                ParsePosition pp = new ParsePosition(0);
                Number n = f.parse("a", pp);
                System.out.println(p + " -> " + f.toPattern() + " [" + lim + "] [" + fm + "] parse a " + n + "@" + pp.getIndex());
            } catch (Exception e) {
                System.out.println(p + " ! " + e.getClass().getName() + ": " + e.getMessage());
            }
        }
    }
}
