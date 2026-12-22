import tools.jackson.core.internal.shaded.fdp.*;

public class Errs {
    interface P { Object get(); }
    static void run(String label, P p) {
        try {
            Object v = p.get();
            System.out.println(label + " = " + v + (v == null ? "" : " " + v.getClass().getSimpleName()));
        } catch (Throwable t) {
            System.out.println(label + " ! " + t);
        }
    }
    static void jdk(String label, P p) { run("  jdk " + label, p); }

    public static void main(String[] args) {
        String[] ds = {"2.5", " 2.5 ", "\t1e3\n", "1x", "", " ", "NaN", "-Infinity", "0x1p3", "1d", "1f", "+.5", "5.", ".", "e5", "1e", "--1", "1_0", "\u00a01", "1e400", "1e-400", "4.9e-324", "0.1"};
        for (String s : ds) {
            String q = "\"" + s.replace("\t", "\\t").replace("\n", "\\n") + "\"";
            run("double " + q, () -> JavaDoubleParser.parseDouble(s));
            jdk("double " + q, () -> Double.parseDouble(s));
            run("float " + q, () -> JavaFloatParser.parseFloat(s));
            jdk("float " + q, () -> Float.parseFloat(s));
        }
        String[] bd = {"2.50", " 2.5", "1e5", "1E+5", "-0.0", "1x", "", ".", "+.5", "5.", "1e2147483648", "0x10", "NaN", "1_0", "1d"};
        for (String s : bd) {
            String q = "\"" + s + "\"";
            run("bigdec " + q, () -> JavaBigDecimalParser.parseBigDecimal(s));
            jdk("bigdec " + q, () -> new java.math.BigDecimal(s));
        }
        String[] bi = {"123", "-0", "+7", " 1", "1x", "", "-", "1.0", "ff"};
        for (String s : bi) {
            String q = "\"" + s + "\"";
            run("bigint " + q, () -> JavaBigIntegerParser.parseBigInteger(s));
            jdk("bigint " + q, () -> new java.math.BigInteger(s));
            run("bigint16 " + q, () -> JavaBigIntegerParser.parseBigInteger(s, 16));
            jdk("bigint16 " + q, () -> new java.math.BigInteger(s, 16));
        }
        run("bigint radix 7", () -> JavaBigIntegerParser.parseBigInteger("12", 7));
        jdk("bigint radix 7", () -> new java.math.BigInteger("12", 7));
        run("bigint radix 99", () -> JavaBigIntegerParser.parseBigInteger("12", 99));
        jdk("bigint radix 99", () -> new java.math.BigInteger("12", 99));
        char[] cs = "xx3.25yy".toCharArray();
        run("double chars", () -> JavaDoubleParser.parseDouble(cs, 2, 4));
        run("double chars bad off", () -> JavaDoubleParser.parseDouble(cs, 6, 4));
        run("double chars neg len", () -> JavaDoubleParser.parseDouble(cs, 0, -1));
        run("bigdec chars", () -> JavaBigDecimalParser.parseBigDecimal(cs, 2, 4));
        run("bigdec chars bad off", () -> JavaBigDecimalParser.parseBigDecimal(cs, 6, 4));
        run("float chars", () -> JavaFloatParser.parseFloat(cs, 2, 4));
        run("double null", () -> JavaDoubleParser.parseDouble((CharSequence) null));
        run("bigdec null", () -> JavaBigDecimalParser.parseBigDecimal((CharSequence) null));
        run("bigint null", () -> JavaBigIntegerParser.parseBigInteger((CharSequence) null));
        run("double sb", () -> JavaDoubleParser.parseDouble(new StringBuilder("6.5")));
    }
}
