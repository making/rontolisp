import java.math.BigDecimal;
import java.math.BigInteger;
import java.text.ChoiceFormat;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.FieldPosition;
import java.text.Format;
import java.text.MessageFormat;
import java.text.NumberFormat;
import java.text.ParsePosition;
import java.util.Locale;

// MessageFormat's number and choice format types: what each style makes, the pattern
// written back, what it writes for numbers and other values, a choice holding arguments,
// the formats got and set, the refusals; the date and time types and parse are left for
// later.
public class Messages {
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

    static String describe(Format f) {
        if (f == null) {
            return "null";
        }
        if (f instanceof DecimalFormat d) {
            return "DecimalFormat(" + d.toPattern() + ")";
        }
        if (f instanceof ChoiceFormat c) {
            return "ChoiceFormat(" + c.toPattern() + ")";
        }
        return f.getClass().getName();
    }

    public static void main(String[] args) {
        Object[] values = {1234.567, -1234.567, 0.5, 1L, 2, -0.0, new BigDecimal("1234.5678"),
            new BigInteger("12345678901234567890"), Double.NaN, Double.POSITIVE_INFINITY, "text", null};
        String[] patterns = {"{0,number}", "{0,number,integer}", "{0,number,currency}", "{0,number,percent}",
            "{0,number,#.##}", "{0,number,0.00E0}", "{0,number,'#'0}", "{0,NUMBER}", "{0, number }",
            "{0,number, integer}", "{0,number,INTEGER}", "{0,number,Percent}", "{0,number,}", "{0,number, }",
            "{0,number,#,##0.00;(#,##0.00)}", "{0,number,{}", "{0,number,a{b}c}", "{0,number,'{'0}",
            "{0,choice,0#none|1#one|1<many}", "{0,choice,0#no|1#{0,number,integer} file|1<{0} files}",
            "{0,choice,-1#neg|0#{1}|1#'{'x'}'}", "{0,CHOICE,0#a|1#b}", "{0,choice,0#a{1,number,percent}b}",
            "{0,number,0;0;0}", "{0,number,0.0.0}", "{0,choice,1#a|0#b}", "{0,choice,abc}", "{0,choice,}",
            "{0,number,compact_short}", "{0,number,compact_long}", "a{0,number}b{1}c{0,number,#}"};
        for (String p : patterns) {
            MessageFormat m;
            try {
                m = new MessageFormat(p, Locale.US);
            } catch (Exception e) {
                System.out.println(s(p) + " ! " + e.getClass().getName() + ": " + s(e.getMessage()));
                continue;
            }
            StringBuilder line = new StringBuilder(s(p) + " -> " + s(m.toPattern()) + " formats");
            for (Format f : m.getFormats()) {
                line.append(' ').append(describe(f));
            }
            line.append(" =");
            for (Object v : values) {
                try {
                    line.append(' ').append(s(m.format(new Object[] {v, 7, 0.25})));
                } catch (Exception e) {
                    line.append(" !").append(e.getClass().getSimpleName()).append(':').append(s(e.getMessage()));
                }
            }
            System.out.println(line);
        }
        for (Locale l : new Locale[] {Locale.ROOT, Locale.ENGLISH, Locale.UK, Locale.CANADA}) {
            MessageFormat m = new MessageFormat("{0,number}|{0,number,integer}|{0,number,currency}|{0,number,percent}", l);
            System.out.println(l.toLanguageTag() + " " + s(m.format(new Object[] {-1234.567})) + " " + s(m.toPattern()));
        }
        // formats got and set
        MessageFormat m = new MessageFormat("{1,number,#.#} and {0} and {1,choice,0#x|1#y}", Locale.US);
        StringBuilder line = new StringBuilder("by argument:");
        for (Format f : m.getFormatsByArgumentIndex()) {
            line.append(' ').append(describe(f));
        }
        System.out.println(line);
        m.setFormat(1, NumberFormat.getPercentInstance(Locale.US));
        m.setFormatByArgumentIndex(1, new DecimalFormat("0.000", DecimalFormatSymbols.getInstance(Locale.US)));
        System.out.println("set: " + s(m.toPattern()) + " " + s(m.format(new Object[] {0.5, 1.25})));
        m.setFormats(new Format[] {null, new ChoiceFormat("0#zero|1#one"), NumberFormat.getIntegerInstance(Locale.US)});
        System.out.println("setFormats: " + s(m.toPattern()) + " " + s(m.format(new Object[] {0.5, 1.25})));
        m.setFormatsByArgumentIndex(new Format[] {NumberFormat.getNumberInstance(Locale.US)});
        System.out.println("byIndex: " + s(m.toPattern()) + " " + s(m.format(new Object[] {0.5, 1.25})));
        try {
            m.setFormat(5, null);
        } catch (Exception e) {
            System.out.println("setFormat 5 ! " + e.getClass().getName() + ": " + s(e.getMessage()));
        }
        m.setFormatByArgumentIndex(9, NumberFormat.getInstance(Locale.US));
        System.out.println("byIndex 9: " + s(m.toPattern()));
        // a format the pattern cannot name
        MessageFormat o = new MessageFormat("{0}", Locale.US);
        DecimalFormat custom = new DecimalFormat("0.0", DecimalFormatSymbols.getInstance(Locale.US));
        custom.setPositivePrefix("+");
        o.setFormat(0, custom);
        System.out.println("custom: " + s(o.toPattern()) + " " + s(o.format(new Object[] {3})));
        o.setFormat(0, NumberFormat.getInstance(Locale.UK));
        System.out.println("UK in US: " + s(o.toPattern()));
        o.setFormat(0, NumberFormat.getCurrencyInstance(Locale.US));
        System.out.println("currency: " + s(o.toPattern()));
        o.setLocale(Locale.UK);
        System.out.println("relocated: " + s(o.toPattern()));
        // equality, a copy, the hash code, the text, the class above
        MessageFormat a = new MessageFormat("x {0,number,#.##} y", Locale.US);
        MessageFormat b = new MessageFormat("x {0,number,#.##} y", Locale.US);
        MessageFormat c = (MessageFormat) a.clone();
        System.out.println("equals " + a.equals(b) + " " + a.equals(c) + " hash " + (a.hashCode() == b.hashCode()) + " "
                + a.hashCode() + " " + new MessageFormat("x {0} y", Locale.US).hashCode() + " "
                + new MessageFormat("", Locale.US).hashCode() + " Format " + (a instanceof Format));
        System.out.println("toString " + s(a.toString().replaceAll("@[0-9a-f]+$", "@HASH")));
        StringBuffer buf = new StringBuffer(">");
        FieldPosition pos = new FieldPosition(0);
        a.format(new Object[] {3.14159}, buf, pos);
        System.out.println("into a buffer " + buf + " " + pos.getBeginIndex() + "-" + pos.getEndIndex());
        System.out.println("format(Object) " + a.format((Object) new Object[] {2.5}));
        System.out.println("static " + MessageFormat.format("{0,number,#.#}|{1,choice,0#a|1#b}", 1.25, 1));
        // a choice in a choice: its '|' is the outer one's unless quoted
        try {
            new MessageFormat("{0,choice,0#none|1#{1,choice,0#x|1#{2}}}", Locale.US);
        } catch (IllegalArgumentException e) {
            System.out.println("nested ! " + e.getMessage());
        }
        MessageFormat n = new MessageFormat("{0,choice,0#none|1#{1,choice,0#x'|'1#{2}}}", Locale.US);
        System.out.println("nested " + n.format(new Object[] {1, 1, "deep"}) + " " + n.format(new Object[] {1, 0, "deep"})
                + " " + n.toPattern());
        // a format of the program's own
        MessageFormat own = new MessageFormat("[{0}]", Locale.US);
        own.setFormat(0, new Format() {
            public StringBuffer format(Object obj, StringBuffer toAppendTo, FieldPosition pos) {
                return toAppendTo.append("<").append(obj).append(">");
            }

            public Object parseObject(String source, ParsePosition pos) {
                return null;
            }
        });
        System.out.println("own " + own.format(new Object[] {"x"}) + " " + own.toPattern());
    }
}
