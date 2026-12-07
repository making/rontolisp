package p;

import java.io.InputStream;
import java.net.URL;
import java.util.Enumeration;

public class Probe {
    static String computed(String s) {
        return new StringBuilder(s).toString();
    }

    static String show(InputStream in) throws Exception {
        if (in == null) {
            return "null";
        }
        String text = new String(in.readAllBytes()).replace("\n", "\\n");
        return "found(" + (text.length() > 40 ? text.substring(0, 40) + "..." : text) + ")";
    }

    public static void main(String[] args) throws Exception {
        String[] names = { "g1/a.txt", "g1/b.md", "g1/s/c.txt", "g2/a.txt", "g2/s/b.txt", "g2/s/t/c.txt", "g2", "g2/",
                "g2/s", "g2/s/", "g3/x.txt", "g3/s/x.txt", "x.txt", "g4/a*b.txt", "g4/aXb.txt", "g5/dir", "g5/dir/",
                "g5/dir/f.txt", "g5/dir/in/f.txt", "g6/y.txt", "g7/a/b/z.txt", "u/z.txt", "/u/z.txt", "/g1/a.txt",
                "p/k.txt", "k2.txt", "p/k3.txt" };
        ClassLoader loader = Probe.class.getClassLoader();
        for (String name : names) {
            String n = computed(name);
            URL url = loader.getResource(n);
            Enumeration<URL> all = loader.getResources(n);
            int count = 0;
            while (all.hasMoreElements()) {
                all.nextElement();
                count++;
            }
            System.out.println("loader " + name + " stream=" + show(loader.getResourceAsStream(n)) + " url="
                    + (url == null ? "null" : "url") + " all=" + count);
        }
        for (String name : new String[] { "k.txt", "/g1/a.txt", "/u/z.txt", "../u/z.txt" }) {
            System.out.println("class " + name + " stream=" + show(Probe.class.getResourceAsStream(computed(name))));
        }
        System.out.println("const class k.txt " + show(Probe.class.getResourceAsStream("k.txt")));
        System.out.println("const loader k2.txt " + show(loader.getResourceAsStream("k2.txt")));
        System.out.println("const class /p/k3.txt url " + (Probe.class.getResource("/p/k3.txt") == null ? "null" : "url"));
    }
}
