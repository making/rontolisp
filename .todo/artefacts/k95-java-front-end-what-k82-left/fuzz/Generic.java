import java.util.*;
import java.util.function.*;
import java.util.stream.*;
public class Generic {
    static final Map<String, Object> ROW = new HashMap<>();
    static <T> T get(String name, Class<T> type) { return type.cast(ROW.get(name)); }
    static <T> T orNull(T x) { return x; }
    static <T extends Comparable<? super T>> T most(Collection<? extends T> all) { return all.isEmpty() ? null : Collections.max(all); }
    static String k(Object o) { return o == null ? "null" : o.getClass().getSimpleName() + ":" + o; }
    static void p(Object o) { System.out.println(k(o)); }
    static class Bean { Integer age; Long size; Boolean on; Double rate; void setAge(Integer a) { age = a; } void setSize(Long s) { size = s; } void setOn(Boolean b) { on = b; } }
    static Integer age(boolean known) { return known ? 1 : get("age", Integer.class); }
    static Boolean on(boolean known) { return known ? true : get("on", Boolean.class); }
    static Object any(boolean known) { return known ? 0L : get("count", Integer.class); }
    static int prim(boolean known) { return known ? 1 : get("n", Integer.class); }
    static Optional<Integer> opt(boolean known) { return Optional.ofNullable(known ? 1 : get("age", Integer.class)); }
    record R(Integer a, Long b, Object c) {}
    public static void main(String[] args) {
        boolean f = args.length > 0, t = !f; ROW.put("n", 7); ROW.put("count", 3); ROW.put("x", 'x');
        p(age(f)); p(age(t)); p(on(f)); p(on(t)); p(any(f)); p(any(t)); p(prim(f)); p(opt(f)); p(opt(t));
        Bean b = new Bean(); b.setAge(f ? 5 : get("age", Integer.class)); b.setSize(f ? 5L : get("size", Long.class)); b.setOn(f ? false : get("on", Boolean.class)); p(b.age); p(b.size); p(b.on); b.age = f ? 6 : get("age", Integer.class); p(b.age); b.rate = f ? 1.5 : get("rate", Double.class); p(b.rate);
        R r = new R(f ? 1 : orNull((Integer) null), f ? 1L : orNull((Long) null), f ? 1L : orNull(5)); p(r);
        Map<String, Object> m = new LinkedHashMap<>(); m.put("a", f ? 1L : get("n", Integer.class)); m.put("b", f ? 1 : get("age", Integer.class)); m.put("c", f ? 'c' : get("n", Integer.class)); m.put("d", f ? 0.5 : most(List.of(3, 9, 4))); m.put("e", f ? 0 : most(new ArrayList<Integer>())); p(m);
        List<Integer> li = new ArrayList<>(); li.add(f ? 1 : orNull((Integer) null)); li.add(f ? 1 : orNull(4)); p(li); Integer[] ai = {f ? 1 : orNull((Integer) null), f ? 2 : orNull(5)}; p(Arrays.toString(ai));
        Supplier<Integer> s = () -> f ? 1 : orNull((Integer) null); p(s.get()); Function<Integer, Integer> g = x -> x > 0 ? x * 2 : orNull((Integer) null); p(g.apply(4)); p(g.apply(-4)); p(Stream.of(1, -1).map(x -> x > 0 ? x * 2 : orNull((Integer) null)).toList().size() > 1 ? 1 : 0);
        try { int n = f ? 1 : orNull((Integer) null); p(n); } catch (NullPointerException e) { p("npe"); } try { p((f ? 1 : orNull((Integer) null)) + 1); } catch (NullPointerException e) { p("npe"); } try { p("" + (f ? 1 : orNull((Integer) null))); } catch (NullPointerException e) { p("npe"); } try { p((Object) (f ? 1 : orNull((Integer) null))); } catch (NullPointerException e) { p("npe"); }
        try { Integer n = f ? 1 : (Integer) orNull((Object) null); p(n); } catch (NullPointerException e) { p("npe"); } try { Integer n = f ? 1 : li.get(0); p(n); } catch (NullPointerException e) { p("npe"); } try { var n = f ? 1 : orNull((Integer) null); p(n); } catch (NullPointerException e) { p("npe"); } try { Integer n = (f ? 1 : orNull((Integer) null)); p(n); } catch (NullPointerException e) { p("npe"); } try { Integer n = f ? 1 : (orNull((Integer) null)); p(n); } catch (NullPointerException e) { p("npe"); }
        try { Integer n = f ? 1 : t ? orNull((Integer) null) : 2; p(n); } catch (NullPointerException e) { p("npe"); } try { Integer n = f ? orNull(1) : t ? null : 2; p(n); } catch (NullPointerException e) { p("npe"); } try { Integer n = t ? orNull((Integer) null) : 0; p(n); } catch (NullPointerException e) { p("npe"); } try { Integer n = t ? Generic.<Integer>orNull(null) : 0; p(n); } catch (NullPointerException e) { p("npe"); }
        try { Integer n = switch (args.length) { case 0 -> orNull((Integer) null); default -> 1; }; p(n); } catch (NullPointerException e) { p("npe"); } try { Integer n = f ? 1 : switch (args.length) { case 0 -> orNull((Integer) null); default -> 1; }; p(n); } catch (NullPointerException e) { p("npe"); } try { Integer n = switch (args.length) { case 0 -> f ? 1 : orNull((Integer) null); default -> 1; }; p(n); } catch (NullPointerException e) { p("npe"); }
        final boolean yes = true; Object c1 = yes ? orNull(5) : 1.5; p(c1); Object c2 = yes ? 1.5 : orNull(5); p(c2); Object c3 = !yes ? 1.5 : orNull(5); p(c3); p(!yes ? 1.5 : orNull(5)); p(List.of(!yes ? 1.5 : orNull(5), f ? 1.5 : orNull(5))); p(Optional.of(f ? 1.5 : orNull(5)).get()); p(Objects.requireNonNull(f ? 1.5 : orNull(5))); p(Stream.of(1, 2).map(x -> x > 1 ? 1.5 : orNull(x)).toList()); p(Arrays.asList(f ? 1.5 : orNull(5))); p(orNull(f ? 1.5 : orNull(5))); p(f ? 'x' : orNull(orNull(5)));
        p(Math.abs(f ? 1L : orNull(-5))); p(Math.max(f ? 1.5 : orNull(5), 2)); p(Integer.toString(f ? 1 : orNull(5))); p(f ? 'a' : get("n", Integer.class)); long total = 0; total += f ? 1 : get("n", Integer.class); p(total); double dd = f ? 1.5f : orNull(16777217); p(dd); if (f ? true : orNull(true)) p("if"); while (f ? true : orNull(false)) p("no"); p(!(f ? true : orNull(false))); int[] a = new int[3]; a[f ? 0 : orNull(2)] = f ? 1 : orNull(8); p(a[2]);
        p(f ? 1 : ROW.get("n")); p(f ? 1L : (Object) 5); p(f ? 1L : Optional.of(5).map(x -> x + 1).get()); p(f ? 1L : Optional.of(5).map(x -> x + 1).orElseThrow()); p(f ? 1L : Optional.of(5).orElseGet(() -> 1)); p(f ? 1L : li.stream().skip(1).reduce(0, (x, y) -> x + y)); p(f ? 1L : Stream.of(1, 2).reduce(0, (x, y) -> x + y, Integer::sum)); p(f ? 1L : Stream.of(3, 4).collect(Collectors.collectingAndThen(Collectors.toList(), l -> l.size()))); p(f ? 1L : Stream.of(3, 4).max(Comparator.naturalOrder()).get());
    }
}
