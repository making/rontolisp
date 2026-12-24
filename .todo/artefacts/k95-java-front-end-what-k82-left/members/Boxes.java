import java.util.function.Supplier;

public class Boxes {

    static void tell(String what, Supplier<Object> ask) {
        String answer;
        try {
            answer = String.valueOf(ask.get());
        }
        catch (NullPointerException e) {
            answer = "NullPointerException";
        }
        catch (RuntimeException e) {
            answer = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        System.out.println(what + " = " + answer);
    }

    public static void main(String[] args) {
        String[] texts = {"0", "1", "-1", "127", "128", "-128", "-129", "0x7f", "0x80", "-0x80", "#7F", "017", "0200", "08", "32767", "32768", "-32768",
                "0x8000", "-0X8000", "99999999999", "", "-", "+5", "--5", "x", "0x", " 1", "+-1", "2147483648"};
        for (String text : texts) {
            tell("Byte.decode(" + text + ")", () -> Byte.decode(text));
            tell("Short.decode(" + text + ")", () -> Short.decode(text));
        }
        tell("Byte.decode(null)", () -> Byte.decode(null));
        tell("Short.decode(null)", () -> Short.decode(null));
        int[] radixes = {2, 8, 10, 16, 36, 1, 37, 0};
        String[] numbers = {"0", "101", "7f", "-80", "zz", "ffffffff", "", "9", "-129", "40000"};
        for (int radix : radixes) {
            for (String number : numbers) {
                tell("Integer.valueOf(" + number + ", " + radix + ")", () -> Integer.valueOf(number, radix));
                tell("Long.valueOf(" + number + ", " + radix + ")", () -> Long.valueOf(number, radix));
                tell("Short.valueOf(" + number + ", " + radix + ")", () -> Short.valueOf(number, radix));
                tell("Byte.valueOf(" + number + ", " + radix + ")", () -> Byte.valueOf(number, radix));
            }
        }
        tell("Integer.valueOf(null, 10)", () -> Integer.valueOf(null, 10));
        tell("Byte.valueOf(null, 10)", () -> Byte.valueOf(null, 10));
        byte[] bytes = {0, 1, 127, -128, -1};
        short[] shorts = {0, 1, 32767, -32768, -1};
        for (int i = 0; i < 5; i++) {
            byte b = bytes[i];
            short s = shorts[i];
            System.out.println(Byte.toUnsignedLong(b) + " " + Short.toUnsignedLong(s) + " " + Byte.toUnsignedInt(b) + " " + Short.toUnsignedInt(s));
            for (int j = 0; j < 5; j++) {
                System.out.print(Byte.compareUnsigned(b, bytes[j]) + "/" + Short.compareUnsigned(s, shorts[j]) + " ");
            }
            System.out.println();
        }
        StringBuilder builder = new StringBuilder("builder");
        StringBuffer buffer = new StringBuffer("buffer");
        String one = new String(builder);
        String two = new String(buffer);
        builder.append("!");
        buffer.append("!");
        System.out.println(one + " " + two + " " + one.equals("builder") + " " + new String(new StringBuilder()).isEmpty());
        tell("new String((StringBuilder) null)", () -> new String((StringBuilder) null));
        tell("new String((StringBuffer) null)", () -> new String((StringBuffer) null));
    }
}
