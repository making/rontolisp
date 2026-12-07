package p;

import java.io.InputStream;

public class Probe3 {
    static String computed(String s) {
        return new StringBuilder(s).toString();
    }

    public static void main(String[] args) throws Exception {
        String[] names = { "ab/c.txt", "a.txt", "b.txt", "abc.txt", "[ab].txt", "{a,b}.txt", "ab", "x\\y.txt" };
        ClassLoader loader = Probe.class.getClassLoader();
        for (String name : names) {
            InputStream in = loader.getResourceAsStream(computed(name));
            System.out.println(name + " " + (in == null ? "null" : "found"));
        }
    }
}
