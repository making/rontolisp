import java.io.*;
import java.util.*;

public class Out2 {

    static final PrintStream FIRST = System.out;

    static class Told extends PrintStream {
        final StringBuilder seen = new StringBuilder();
        private final ByteArrayOutputStream bytes;
        Told(ByteArrayOutputStream bytes) { super(bytes); this.bytes = bytes; }
        public void println(Object o) { seen.append("println(Object ").append(o == null ? "null" : o.getClass().getSimpleName()).append(") "); super.println(o); }
        public void println(String o) { seen.append("println(String) "); super.println(o); }
        public void println() { seen.append("println() "); super.println(); }
        public void println(int o) { seen.append("println(int) "); super.println(o); }
        public void print(Object o) { seen.append("print(Object ").append(o == null ? "null" : o.getClass().getSimpleName()).append(") "); super.print(o); }
        public void print(String o) { seen.append("print(String) "); super.print(o); }
        public void print(char o) { seen.append("print(char) "); super.print(o); }
        public void flush() { seen.append("flush() "); super.flush(); }
        public void close() { seen.append("close() "); super.close(); }
        String end() { String s = seen + "[" + bytes.toString().replace("\n", "|") + "]"; seen.setLength(0); bytes.reset(); return s; }
    }

    public static void main(String[] args) throws Exception {
        Told told = new Told(new ByteArrayOutputStream());
        System.setOut(told);
        IO.println("text");
        FIRST.println("IO.println(text): " + told.end());
        IO.println(5);
        FIRST.println("IO.println(5): " + told.end());
        IO.println('c');
        FIRST.println("IO.println(c): " + told.end());
        IO.println((Object) null);
        FIRST.println("IO.println(null): " + told.end());
        IO.println();
        FIRST.println("IO.println(): " + told.end());
        IO.print("text");
        FIRST.println("IO.print(text): " + told.end());
        IO.print(2.5);
        FIRST.println("IO.print(2.5): " + told.end());
        System.setIn(new ByteArrayInputStream("a\nb\nc\n".getBytes()));
        FIRST.println(IO.readln());
        FIRST.println("readln: " + told.end());
        FIRST.println(IO.readln("give> "));
        FIRST.println("readln(prompt): " + told.end());
        System.setIn(new ByteArrayInputStream("d\ne\n".getBytes()));
        FIRST.println(IO.readln());
        FIRST.println(IO.readln());
        System.out.println(5);
        FIRST.println("System.out.println(5): " + told.end());
        System.out.printf("%d%n", 5);
        FIRST.println("printf: " + told.end());
        System.out.println(new int[0].length + "x");
        FIRST.println("println(String): " + told.end());
        PrintStream err = System.err;
        System.setErr(told);
        new IllegalStateException("s", new RuntimeException("cause")).printStackTrace();
        FIRST.println("trace: " + told.end().replaceAll("\\|?\tat [^|]*", "").replaceAll("\\|\t\\.\\.\\. \\d+ more", ""));
        Thread t = new Thread(() -> { throw new IllegalStateException("t"); }, "tt");
        t.start();
        t.join();
        FIRST.println("thread: " + told.end().replaceAll("\\|?\tat [^|]*", ""));
        System.out.close();
        FIRST.println("close: " + told.end());
        System.setErr(err);
        System.setOut(FIRST);
        System.setErr(null);
        System.setIn(null);
        FIRST.println(System.in + " " + System.err);
        try {
            IO.readln();
            FIRST.println("the reader made before");
        }
        catch (Throwable e) {
            FIRST.println(e.getClass().getName());
        }
    }
}
