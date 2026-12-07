package p;

import java.io.InputStream;

public class Probe2 {
    static String computed(String s) {
        return new StringBuilder(s).toString();
    }

    static String show(InputStream in) throws Exception {
        if (in == null) {
            return "null";
        }
        String text = new String(in.readAllBytes()).replace("\n", "\\n");
        return "found(" + text + ")";
    }

    public static void main(String[] args) throws Exception {
        String[] names = { "h1/b.txt", "h1/b/b.txt", "h1/x/y/b.txt", "h1/b", "h1/x", "h2/.txt", "h2/t.txt", "h3/d1",
                "h3/d1/", "h3/d1/f.txt", "h4/a?c.txt", "h4/abc.txt", "h5/q/r.txt", "h5/q", "h5", "top.txt", "META-INF/native-image/probe/probe/reachability-metadata.json" };
        ClassLoader loader = Probe.class.getClassLoader();
        for (String name : names) {
            System.out.println(name + " " + show(loader.getResourceAsStream(computed(name))));
        }
    }
}
