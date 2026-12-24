import java.io.*;
import java.util.*;
import java.util.function.*;

// More members the library lacked: what a JDK answers and refuses
public class Mem3 {
    interface Act {
        Object run() throws Exception;
    }

    static void show(String label, Act run) {
        String value;
        try {
            Object answer = run.run();
            value = answer instanceof Object[] array ? Arrays.toString(array) : String.valueOf(answer);
        } catch (Exception e) {
            String message = e.getMessage();
            value = e.getClass().getName() + (message == null || message.startsWith("Cannot ") ? "" : " " + message);
        }
        System.out.println(label + ": " + value);
    }

    public static void main(String[] args) {
        for (String text : new String[] {"a\nb\r\nc", "", "\n", "a\n", "a\r", "a\r\n\r\nb", "\r\n", "x\n\ny\n\n", "one"}) {
            show("readAllLines " + text.replace("\n", "\\n").replace("\r", "\\r"), () -> new StringReader(text).readAllLines());
            show("readAllAsString " + text.replace("\n", "\\n").replace("\r", "\\r"), () -> new StringReader(text).readAllAsString().replace("\n", "\\n").replace("\r", "\\r"));
        }
        show("readAllLines twice", () -> { Reader r = new StringReader("a\nb"); return r.readAllLines() + " " + r.readAllLines() + " " + r.readAllAsString().length() + " " + r.read(); });
        show("readAllLines after a read", () -> { Reader r = new StringReader("ab\ncd"); r.read(); return r.readAllLines() + " " + r.read(); });
        show("readAllLines closed", () -> { Reader r = new StringReader("a"); r.close(); return r.readAllLines(); });
        show("readAllAsString closed", () -> { Reader r = new StringReader("a"); r.close(); return r.readAllAsString(); });
        show("readAllLines buffered", () -> { BufferedReader r = new BufferedReader(new StringReader("a\rb\n")); r.readLine(); return r.readAllLines() + " " + r.readLine(); });
        show("readAllLines mutable", () -> { List<String> l = new StringReader("a").readAllLines(); l.add("b"); return l; });
        show("readAllLines class", () -> new StringReader("a").readAllLines().getClass().getName() + " " + new StringReader("").readAllLines().getClass().getName());
        show("readAllLines long", () -> { String line = "x".repeat(20000); List<String> l = new StringReader(line + "\n" + line).readAllLines(); return l.size() + " " + l.get(1).length(); });
        String s = "x-12y+7fz";
        show("parseInt", () -> Integer.parseInt(s, 1, 4, 10) + " " + Integer.parseInt(s, 5, 8, 16) + " " + Integer.parseInt(new StringBuilder("0042"), 0, 4, 10) + " " + Integer.parseInt("-2147483648", 0, 11, 10)
                + " " + Long.parseLong(s, 1, 4, 10) + " " + Long.parseLong("-9223372036854775808", 0, 20, 10) + " " + Integer.parseInt("+5", 0, 2, 10));
        show("parseInt empty", () -> Integer.parseInt(s, 2, 2, 10));
        show("parseInt sign", () -> Integer.parseInt(s, 1, 2, 10));
        show("parseInt letter", () -> Integer.parseInt(s, 0, 4, 10));
        show("parseInt letter later", () -> Integer.parseInt(s, 1, 5, 10));
        show("parseInt overflow", () -> Integer.parseInt("x99999999999", 1, 12, 10));
        show("parseInt begin", () -> Integer.parseInt(s, -1, 4, 10));
        show("parseInt end", () -> Integer.parseInt(s, 1, 40, 10));
        show("parseInt order", () -> Integer.parseInt(s, 4, 1, 10));
        show("parseInt radix", () -> Integer.parseInt(s, 1, 4, 99));
        show("parseInt radix low", () -> Integer.parseInt(s, 1, 4, 1));
        show("parseInt null", () -> Integer.parseInt(null, 1, 4, 10));
        show("parseInt radix and range", () -> Integer.parseInt(s, 9, 4, 99));
        show("parseLong empty", () -> Long.parseLong(s, 2, 2, 10));
        show("parseLong letter", () -> Long.parseLong(s, 0, 4, 10));
        show("parseLong overflow", () -> Long.parseLong("99999999999999999999", 0, 20, 10));
        show("parseLong begin", () -> Long.parseLong(s, -1, 4, 10));
        int[][] pairs = {{0b101101, 0b111000}, {-1, 0xFF00}, {0x12345678, 0x0F0F0F0F}, {0, -1}, {-1, 0}, {0x80000000, 0x80000001}, {12345, -1}, {-5, 0x7FFFFFFF}};
        StringBuilder bits = new StringBuilder();
        for (int[] each : pairs) {
            bits.append(Integer.compress(each[0], each[1])).append(' ').append(Integer.expand(each[0], each[1])).append(' ').append(Long.compress(each[0], each[1])).append(' ')
                .append(Long.expand(each[0], each[1])).append(' ').append(Long.compress((long) each[0] << 20 | 5, (long) each[1] << 17 | 3)).append(' ').append(Long.expand((long) each[0] << 20 | 5, (long) each[1] << 17 | 3)).append("; ");
        }
        System.out.println(bits);
        Deque<Integer> deque = new ArrayDeque<>(List.of(1, 2));
        Queue<Integer> lifo = Collections.asLifoQueue(deque);
        show("asLifoQueue", () -> { lifo.add(3); lifo.offer(4); return lifo + " " + lifo.peek() + " " + lifo.element() + " " + lifo.poll() + " " + lifo.remove() + " " + lifo.size() + " " + deque + " " + lifo.contains(2) + lifo.remove(2) + lifo.isEmpty() + " " + Arrays.toString(lifo.toArray()) + " " + lifo.iterator().next(); });
        show("asLifoQueue equals", () -> lifo.equals(deque) + " " + lifo.equals(lifo) + " " + (lifo.hashCode() == deque.hashCode()) + " " + lifo.getClass().getName() + " " + new ArrayList<>(lifo));
        show("asLifoQueue all", () -> { lifo.addAll(List.of(7, 8)); String a = lifo.toString(); lifo.retainAll(List.of(7, 1)); String b = lifo.toString(); lifo.removeAll(List.of(7)); lifo.forEach(x -> {}); return a + b + lifo + lifo.containsAll(List.of(1)) + lifo.removeIf(x -> x == 1) + lifo.stream().count(); });
        show("asLifoQueue empty", () -> { lifo.clear(); return lifo.peek() + " " + lifo.poll(); });
        show("asLifoQueue element", () -> lifo.element());
        show("asLifoQueue remove", () -> lifo.remove());
        show("asLifoQueue null", () -> Collections.asLifoQueue(null));
        show("asLifoQueue add null", () -> lifo.add(null));
        show("asLifoQueue linked", () -> { Queue<String> q = Collections.asLifoQueue(new LinkedList<>()); q.add("a"); q.add(null); q.add("b"); return q + " " + q.poll() + q.poll() + q.poll() + q.poll(); });
    }
}
