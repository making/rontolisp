import java.text.*;
import java.util.*;
// MessageFormat: which styles are trimmed, the types left for later, a null locale.
public class MessageStyles {
    public static void main(String[] a) {
        for (String p : new String[] {"{0,number, #.##}", "{0,number,#.## }", "{0,choice, 0#a| 1#b }", "{0,number,integer }", "{0,date}", "{0,time,short}", "{0,list}", "{0,dtf_date}", "{0,iso_date}", "{0,Date}", "{0,choice,0#a}{1,number}", "{0,number,¤#}", "{0,number,'}'0}", "{0,number,''0}", "{0,choice,0#a''b}", "{0,number,a''b0}"}) {
            try {
                MessageFormat m = new MessageFormat(p, Locale.US);
                StringBuilder f = new StringBuilder();
                for (Format x : m.getFormats()) f.append(x instanceof DecimalFormat d ? "D(" + d.toPattern() + ")" : x instanceof ChoiceFormat c ? "C(" + c.toPattern() + ")" : x == null ? "null" : x.getClass().getSimpleName()).append(' ');
                System.out.println(p + " -> " + m.toPattern() + " | " + f + "| " + m.format(new Object[] {1.5, 2}));
            } catch (Exception e) {
                System.out.println(p + " ! " + e.getClass().getName() + ": " + e.getMessage());
            }
        }
        try { new MessageFormat("{0,number}", (Locale) null); } catch (NullPointerException e) { System.out.println("null locale ! " + e.getMessage()); }
        try { MessageFormat n = new MessageFormat("{0}", (Locale) null); n.applyPattern("{0,number}"); System.out.println("apply null locale " + n.toPattern() + " " + n.getFormats()[0]); } catch (Exception e) { System.out.println("apply null locale ! " + e); }
        MessageFormat c = new MessageFormat("{0,choice,0#{1}|1#x}", Locale.US);
        System.out.println("choice of arguments past " + c.format(new Object[] {0}) + " / " + c.format(new Object[] {0, null}));
    }
}
