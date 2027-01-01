import java.util.*;
public class LongW {
    interface Made { String of(Object n); }
    public static void main(String[] args) {
        Object[] numbers = {5L, 1L, 0L, -5L, -1L, 2147483648L, -2147483647L, -2147483648L, -2147483649L, 99999999999L, -99999999999L, Long.MIN_VALUE, Long.MAX_VALUE, null};
        String[][] controls = {{"%", "d|"}, {"%-", "d|"}, {"%0", "d|"}, {"%+", "d|"}, {"%", "s|"}, {"%-", "s|"}, {"%.", "s|"}, {"%.", "f|"}, {"%-8.", "f|"}, {"%", ".2f|"}, {"%", "x|"}, {"%", "c|"}, {"%", "b|"}, {"%", "h|"}, {"%", "tF|"}, {"%", "%|"}, {"%", "n|"}, {"%", "$d|"}, {"", ": %d|"}, {"%d of ", "|"}, {"%<", "d|"}, {"%1$", "d|"}, {"%,", "d|"}, {"% ", "d|"}, {"%(", "d|"}, {"%#", "x|"}, {"%", ""}};
        for (String[] c : controls) {
            for (Object n : numbers) {
                String control = c[0] + n + c[1];
                char k = control.replaceAll("[^a-zA-Z%]*$", "").isEmpty() ? 'd' : control.replaceAll("[^a-zA-Z%]*$", "").charAt(control.replaceAll("[^a-zA-Z%]*$", "").length() - 1);
                Object a = c[1].startsWith("s") || c[1].startsWith("b") || c[1].startsWith("h") ? "abcdefgh" : c[1].contains("f") ? (Object) 1.5 : c[1].startsWith("c") ? (Object) 'c' : c[1].startsWith("tF") ? (Object) java.time.LocalDate.of(2026, 1, 2) : (Object) 42;
                String r;
                try { r = "'" + String.format(control, a, a).replace("\n", "\\n") + "'"; }
                catch (Throwable e) { r = e.toString(); }
                System.out.println(control + " -> " + r);
            }
        }
    }
}
