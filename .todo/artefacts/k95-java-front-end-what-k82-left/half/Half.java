import java.util.*;
import java.util.stream.*;

// A surrogate written alone and the halves of a pair written one after the other, to the standard output.
public class Half {
    static void end(String label) {
        System.out.println("|" + label);
    }

    public static void main(String[] args) {
        String s = "a\uD83D\uDE00b";
        for (char c : s.toCharArray()) {
            System.out.print(c);
        }
        end("chars");
        s.chars().forEach(c -> System.out.print((char) c));
        end("ints");
        for (int i = s.length() - 1; i >= 0; i--) {
            System.out.print(s.charAt(i));
        }
        end("back");
        for (int i = 0; i < s.length(); i++) {
            System.out.print(s.substring(i, i + 1));
        }
        end("substring");
        for (char c : s.toCharArray()) {
            System.out.print(c + " ");
        }
        end("spaced");
        for (char c : s.toCharArray()) {
            System.out.println(c);
        }
        end("lines");
        s.chars().mapToObj(c -> (char) c).forEach(System.out::print);
        end("boxes");
        for (String part : s.split("")) {
            System.out.print(part);
        }
        end("split");
        System.out.print('\uD83D');
        System.out.print("");
        System.out.print('\uDE00');
        end("empty between");
        System.out.print('\uD83D');
        System.out.flush();
        System.out.print('\uDE00');
        end("flush between");
        System.out.print('\uD83D');
        System.out.print("x");
        System.out.print('\uDE00');
        end("x between");
        System.out.print('\uD83D');
        System.out.print('\uD83D');
        System.out.print('\uDE00');
        end("high high low");
        System.out.print('\uD83D');
        System.out.println();
        System.out.print('\uDE00');
        end("line between");
        System.out.print('\uD83D');
        System.out.printf("%c", '\uDE00');
        end("printf");
        System.out.print("\uD83D");
        System.out.append('\uDE00').append("\uD83D").append("\uDE00");
        end("append");
        System.out.println("inner \uD83D x \uDE00 y");
        System.out.println(new char[] {'a', '\uDE00', 'b'});
        System.out.print('\uD83D');
        System.out.write('w');
        System.out.print('\uDE00');
        end("write between");
        System.err.print('\uD83D');
        System.out.print("e");
        System.err.print('\uDE00');
        System.err.println("|err");
        System.out.print('\uD83D');
    }
}
