import java.util.*;

// A StringBuilder and a StringBuffer are each Comparable to their own class: compareTo's
// numbers, instanceof, a sort, a sorted set, a raw comparison across the two classes.
public class BuilderOrder {
    static String tried(java.util.function.Supplier<Object> s) {
        try { return String.valueOf(s.get()); } catch (RuntimeException e) { return e.getClass().getName() + ": " + e.getMessage(); }
    }
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void main(String[] args) {
        String[][] pairs = {{"abc", "abd"}, {"abd", "abc"}, {"ab", "abcd"}, {"abcd", "ab"}, {"", "a"}, {"a", ""}, {"", ""},
            {"same", "same"}, {"A", "a"}, {"é", "e"}, {"😀", "￿"}, {"x\ud800", "x\udc00"}, {"aZ", "aĀ"}};
        for (String[] p : pairs) {
            StringBuilder a = new StringBuilder(p[0]);
            StringBuilder b = new StringBuilder(p[1]);
            StringBuffer c = new StringBuffer(p[0]);
            StringBuffer d = new StringBuffer(p[1]);
            System.out.println(a.compareTo(b) + " " + c.compareTo(d) + " " + p[0].compareTo(p[1]));
        }
        StringBuilder sb = new StringBuilder("q");
        StringBuffer sf = new StringBuffer("q");
        Object o = sb;
        Object f = sf;
        System.out.println((o instanceof Comparable) + " " + (f instanceof Comparable) + " " + (o instanceof CharSequence));
        Comparable<StringBuilder> cb = sb;
        Comparable<StringBuffer> cf = sf;
        System.out.println(cb.compareTo(new StringBuilder("p")) + " " + cf.compareTo(new StringBuffer("r")));
        List<StringBuilder> l = new ArrayList<>();
        for (String s : new String[] {"pear", "apple", "fig", "apples", "", "Fig"}) {
            l.add(new StringBuilder(s));
        }
        Collections.sort(l);
        System.out.println(l);
        TreeSet<StringBuffer> t = new TreeSet<>();
        for (String s : new String[] {"b", "a", "c", "a"}) {
            t.add(new StringBuffer(s));
        }
        System.out.println(t + " " + t.size());
        System.out.println(Collections.max(l) + " " + Collections.min(l));
        Object[] arr = {new StringBuilder("z"), new StringBuilder("y")};
        Arrays.sort(arr);
        System.out.println(Arrays.toString(arr));
        Comparable raw = sb;
        System.out.println(tried(() -> raw.compareTo(sf)));
        System.out.println(tried(() -> raw.compareTo("q")));
        System.out.println(tried(() -> raw.compareTo(null)));
        System.out.println(tried(() -> sb.compareTo(null)));
        Comparator<StringBuilder> natural = Comparator.naturalOrder();
        System.out.println(natural.compare(new StringBuilder("m"), new StringBuilder("n")));
        System.out.println(Objects.compare(new StringBuilder("m"), new StringBuilder("m"), Comparator.naturalOrder()));
    }
}
