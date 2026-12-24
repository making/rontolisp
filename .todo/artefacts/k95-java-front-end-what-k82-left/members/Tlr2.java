import java.util.*;
import java.util.concurrent.*;
import java.util.stream.*;

public class Tlr2 {

    interface Act { Object run() throws Exception; }

    static void line(String name, Act act) {
        String text;
        try {
            text = String.valueOf(act.run());
        }
        catch (Exception e) {
            text = e.toString();
        }
        System.out.println(name + ": " + text);
    }

    public static void main(String[] args) throws Exception {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        line("same", () -> r == ThreadLocalRandom.current());
        ThreadLocalRandom[] other = new ThreadLocalRandom[1];
        Thread t = new Thread(() -> other[0] = ThreadLocalRandom.current());
        t.start();
        t.join();
        line("same in a thread", () -> r == other[0]);
        line("class", () -> r.getClass().getName() + " " + (((Object) r) instanceof Random));
        line("seed", () -> { r.setSeed(5); return "set"; });
        line("bound 0", () -> r.nextInt(0));
        line("bounds", () -> r.nextInt(5, 5));
        line("long 0", () -> r.nextLong(0));
        line("long bounds", () -> r.nextLong(5, 5));
        line("double 0", () -> r.nextDouble(0));
        line("double bounds", () -> r.nextDouble(1, 1));
        line("double nan", () -> r.nextDouble(Double.NaN));
        line("double inf", () -> r.nextDouble(0, Double.POSITIVE_INFINITY));
        line("float 0", () -> r.nextFloat(0));
        line("ints -1", () -> r.ints(-1));
        line("ints bounds", () -> r.ints(3, 5, 5));
        line("doubles bounds", () -> r.doubles(3, 5, 5));
        line("gauss", () -> r.nextGaussian(1, -1));
        line("gauss nan", () -> r.nextGaussian(1, Double.NaN));
        line("gauss 0", () -> r.nextGaussian(7, 0));
        line("range", () -> { for (int i = 0; i < 10000; i++) { int x = r.nextInt(3, 9); if (x < 3 || x >= 9) return x; } return "in"; });
        line("range neg", () -> { for (int i = 0; i < 1000; i++) { int x = r.nextInt(-9, -3); if (x < -9 || x >= -3) return x; } return "in"; });
        line("all", () -> { Set<Integer> s = new TreeSet<>(); for (int i = 0; i < 10000; i++) s.add(r.nextInt(6)); return s; });
        line("stream", () -> r.ints(1000, 0, 4).boxed().collect(Collectors.toCollection(TreeSet::new)));
        line("exp", () -> { double sum = 0; for (int i = 0; i < 100000; i++) { double x = r.nextExponential(); if (x < 0) return x; sum += x; } return Math.abs(sum / 100000 - 1) < 0.05; });
        line("mean", () -> { double sum = 0, sq = 0; for (int i = 0; i < 100000; i++) { double x = r.nextGaussian(10, 2); sum += x; sq += (x - 10) * (x - 10); } return Math.abs(sum / 100000 - 10) < 0.1 && Math.abs(sq / 100000 - 4) < 0.2; });
        line("shuffle", () -> { List<Integer> l = new ArrayList<>(List.of(1, 2, 3, 4)); Collections.shuffle(l, r); Collections.sort(l); return l; });
        line("bytes", () -> { byte[] b = new byte[5]; r.nextBytes(b); return b.length; });
        Runtime rt = Runtime.getRuntime();
        line("memory", () -> rt.totalMemory() > 0 && rt.freeMemory() >= 0 && rt.freeMemory() <= rt.totalMemory() && rt.totalMemory() <= rt.maxMemory());
    }
}
