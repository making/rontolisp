import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public class Fit {
    static long pow2(long wanted) {
        long length = 1;
        while (length < wanted && length < (1L << 30)) {
            length <<= 1;
        }
        return length;
    }

    // candidate: at least as many places as updating threads, then the elements over the density, plus one
    static long candidate(int c, float f, int l, boolean inDouble) {
        int at = Math.max(c, l);
        long size = inDouble ? (long) (1.0 + (double) at / (double) f) : (long) (1.0 + at / f);
        return pow2(size);
    }

    public static void main(String[] args) throws Exception {
        List<String> lines = Files.readAllLines(Path.of("Chm.jdk.out"));
        for (boolean inDouble : new boolean[] { true, false }) {
            int bad = 0;
            int checked = 0;
            for (String line : lines) {
                if (!line.startsWith("(") || line.contains("Exception") || line.contains("more") || line.contains("Inf") || line.contains("MAX")) {
                    continue;
                }
                String inside = line.substring(1, line.indexOf(')'));
                String[] parts = inside.split(", ");
                if (parts.length == 1) {
                    continue;
                }
                int c = Integer.parseInt(parts[0]);
                float f = Float.parseFloat(parts[1]);
                int l = parts.length == 3 ? Integer.parseInt(parts[2]) : 1;
                long observed = Long.parseLong(line.substring(line.indexOf("-> ") + 3));
                long predicted = Math.max(4, candidate(c, f, l, inDouble));
                checked++;
                if (predicted != observed) {
                    bad++;
                    if (bad < 10) {
                        System.out.println((inDouble ? "double " : "float ") + line + " predicted " + predicted);
                    }
                }
            }
            System.out.println((inDouble ? "double" : "float") + ": " + bad + " of " + checked + " differ");
        }
    }
}
