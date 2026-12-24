import static java.lang.System.err;
import static java.lang.System.out;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;

public class Out4 {

    static final PrintStream FIRST = System.out;

    static class Loud extends PrintStream {

        Loud(OutputStream under) {
            super(under, true);
        }

        public void println(String s) {
            super.println(s.toUpperCase());
        }

    }

    interface Act { void run() throws Exception; }

    static String captured(Act act) throws Exception {
        PrintStream was = System.out;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        System.setOut(new PrintStream(bytes));
        try {
            act.run();
        }
        finally {
            System.setOut(was);
        }
        return bytes.toString().replace("\n", "|");
    }

    public static void main(String[] args) throws Exception {
        System.out.println("same " + (FIRST == System.out));
        System.out.println(captured(() -> {
            System.out.println("one");
            System.out.print('c');
            System.out.print(1.5);
            System.out.println();
            System.out.printf("%d-%s%n", 3, "x");
            System.out.format("%5.2f", 2.0).println("after");
            out.println("static import");
            System.out.println(new char[] {'a', 'b'});
            System.out.write(65);
            System.out.write("BC".getBytes());
            System.out.append("d").append('e').append("xfghx", 1, 4);
            IO.println("io");
            IO.print("p");
            List.of(1, 2).forEach(System.out::println);
        }));
        Consumer<String> kept = System.out::println;
        System.out.println(captured(() -> {
            kept.accept("kept goes to the first");
            Consumer<String> inner = System.out::println;
            inner.accept("inner");
        }));
        System.setOut(new Loud(FIRST));
        System.out.println("loud");
        System.out.println(5);
        System.out.print(6);
        out.println("imported");
        System.out.println((Object) "object");
        System.setOut(new PrintStream(FIRST, true, "UTF-8"));
        System.out.println("こんにちは \uD83D\uDE00 é");
        System.setOut(new PrintStream(FIRST, true, StandardCharsets.UTF_8));
        System.out.println("charset");
        System.setOut(FIRST);
        PrintStream wasErr = System.err;
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        System.setErr(new PrintStream(errors));
        System.err.println("to err");
        err.print("x");
        new IllegalStateException("boom").printStackTrace();
        Thread t = new Thread(() -> { throw new IllegalArgumentException("in thread"); }, "worker");
        t.start();
        t.join();
        System.setErr(wasErr);
        String text = errors.toString();
        System.out.println(text.lines().filter(l -> !l.startsWith("\tat")).toList());
        InputStream wasIn = System.in;
        System.setIn(new ByteArrayInputStream("first line\n42 43\nlast".getBytes()));
        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));
        System.out.println(reader.readLine());
        System.out.println(reader.readLine() + "/" + reader.readLine() + "/" + reader.readLine());
        System.setIn(new ByteArrayInputStream("7 8\nnine\n".getBytes()));
        Scanner scanner = new Scanner(System.in);
        System.out.println(scanner.nextInt() + scanner.nextInt() + scanner.next());
        System.setIn(new ByteArrayInputStream("line for io\nsecond\n".getBytes()));
        System.out.println(IO.readln() + "/" + IO.readln("prompt> ") + "/" + IO.readln());
        System.setIn(wasIn);
        System.out.println(System.in == wasIn);
        PrintStream buffered = new PrintStream(new BufferedOutputStream(FIRST), false);
        System.setOut(buffered);
        System.out.println("buffered");
        FIRST.println("before the flush");
        System.out.flush();
        System.setOut(null);
        try {
            System.out.println("x");
        }
        catch (NullPointerException e) {
            FIRST.println("null out");
        }
        System.setOut(FIRST);
        System.setErr(System.out);
        System.err.println("err is out");
    }
}
