import tools.jackson.core.internal.shaded.fdp.*;

public class Errs2 {
    interface P { Object get(); }
    static void run(String label, P p) {
        try {
            Object v = p.get();
            System.out.println(label + " = " + v);
        } catch (Throwable t) {
            System.out.println(label + " ! " + t);
        }
    }
    static void both(String kind, String s) {
        run(kind + " fdp \"" + s + "\"", () -> kind.equals("bd") ? JavaBigDecimalParser.parseBigDecimal(s) : JavaBigIntegerParser.parseBigInteger(s));
        run(kind + " jdk \"" + s + "\"", () -> kind.equals("bd") ? new java.math.BigDecimal(s) : new java.math.BigInteger(s));
    }

    public static void main(String[] args) {
        for (String s : new String[] {"1e2147483647", "1e2147483648", "1e-2147483647", "1e-2147483648", "1e-2147483649",
                "0.1e2147483647", "10e2147483647", "1.5e2147483647", "0.1e-2147483647", "0.01e-2147483647", "1e+2147483647",
                "1e9999999999", "1e00000000001", "1e0000000000", "\u0661\u0662", "1\u0662", "1e\u0662", "1.\u0662", "-", "+", "1e+", "0e5", "00.10"}) {
            both("bd", s);
        }
        for (String s : new String[] {"\u0661\u0662", "1\u0662", "+", "--1", "0001", "+-1"}) {
            both("bi", s);
        }
        run("bi radix bad empty", () -> JavaBigIntegerParser.parseBigInteger("", 99));
        run("bi radix bad x", () -> JavaBigIntegerParser.parseBigInteger("x", 99));
        run("bi radix 1", () -> JavaBigIntegerParser.parseBigInteger("1", 1));
        run("bi radix 36", () -> JavaBigIntegerParser.parseBigInteger("zz", 36));
        run("bi radix 37", () -> JavaBigIntegerParser.parseBigInteger("zz", 37));
        run("bi radix 2", () -> JavaBigIntegerParser.parseBigInteger("102", 2));
        run("bi chars empty", () -> JavaBigIntegerParser.parseBigInteger(new char[0]));
        run("bi chars off", () -> JavaBigIntegerParser.parseBigInteger("xx12".toCharArray(), 2, 2));
        run("bi chars bad off", () -> JavaBigIntegerParser.parseBigInteger("xx12".toCharArray(), 3, 2));
        run("bi cs bad off", () -> JavaBigIntegerParser.parseBigInteger("xx12", 3, 2));
        run("bi cs empty slice", () -> JavaBigIntegerParser.parseBigInteger("xx12", 1, 0));
        run("bd empty slice", () -> JavaBigDecimalParser.parseBigDecimal("xx12", 1, 0));
        run("d empty slice", () -> JavaDoubleParser.parseDouble("xx12", 1, 0));
        run("d cs slice", () -> JavaDoubleParser.parseDouble("x 12 y", 1, 4));
        run("d cs neg off", () -> JavaDoubleParser.parseDouble("x12", -1, 2));
        run("d chars", () -> JavaDoubleParser.parseDouble("2.25".toCharArray()));
        run("f chars bad", () -> JavaFloatParser.parseFloat("2.25".toCharArray(), 2, 3));
        run("d bytes", () -> JavaDoubleParser.parseDouble("2.75".getBytes()));
        run("d bytes slice", () -> JavaDoubleParser.parseDouble("x2.75".getBytes(), 1, 4));
        run("d bytes nonascii", () -> JavaDoubleParser.parseDouble("2\u00e9".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)));
        run("bd chars null", () -> JavaBigDecimalParser.parseBigDecimal((char[]) null));
        run("d long", () -> JavaDoubleParser.parseDouble("0." + "0".repeat(400) + "1e400"));
        run("bd huge digits", () -> JavaBigDecimalParser.parseBigDecimal("1" + "0".repeat(2000) + ".5").precision());
        run("bi huge digits", () -> JavaBigIntegerParser.parseBigInteger("9".repeat(3000)).bitLength());
    }
}
