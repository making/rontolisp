import java.util.*;
public class HtEmpty {
    interface Act { Object run(); }
    static void t(String n, Act a) { try { System.out.println(n + " " + a.run()); } catch (RuntimeException e) { System.out.println(n + " " + e); } }
    public static void main(String[] args) {
        Hashtable<String, Integer> none = new Hashtable<>();
        Hashtable<String, Integer> one = new Hashtable<>(Map.of("k", 1));
        for (int k = 0; k < 2; k++) {
            Hashtable<String, Integer> h = k == 0 ? none : one;
            t("elements", () -> { Enumeration<Integer> e = h.elements(); while (e.hasMoreElements()) e.nextElement(); return e.nextElement(); });
            t("keys", () -> { Enumeration<String> e = h.keys(); while (e.hasMoreElements()) e.nextElement(); return e.nextElement(); });
            t("keySet next", () -> { Iterator<String> e = h.keySet().iterator(); while (e.hasNext()) e.next(); return e.next(); });
            t("values next", () -> { Iterator<Integer> e = h.values().iterator(); while (e.hasNext()) e.next(); return e.next(); });
            t("entrySet next", () -> { Iterator<Map.Entry<String, Integer>> e = h.entrySet().iterator(); while (e.hasNext()) e.next(); return e.next(); });
            t("keySet remove", () -> { h.keySet().iterator().remove(); return 0; });
            t("values remove", () -> { h.values().iterator().remove(); return 0; });
            t("entrySet remove", () -> { h.entrySet().iterator().remove(); return 0; });
            t("removed twice", () -> { Hashtable<String, Integer> c = new Hashtable<>(h); Iterator<String> e = c.keySet().iterator(); while (e.hasNext()) e.next(); e.remove(); e.remove(); return 0; });
            t("asIterator remove", () -> { h.elements().asIterator().remove(); return 0; });
            t("asIterator next", () -> { Iterator<Integer> e = h.elements().asIterator(); while (e.hasNext()) e.next(); return e.next(); });
            t("changed", () -> { Hashtable<String, Integer> c = new Hashtable<>(h); Iterator<String> e = c.keySet().iterator(); c.put("z", 2); return e.next(); });
            t("changed enum", () -> { Hashtable<String, Integer> c = new Hashtable<>(h); Enumeration<String> e = c.keys(); c.put("z", 2); return e.nextElement(); });
        }
        Vector<Integer> v = new Vector<>();
        t("vector", () -> v.elements().nextElement());
        t("vector iterator", () -> v.iterator().next());
        t("vector list iterator", () -> v.listIterator().previous());
        t("vector remove", () -> { v.iterator().remove(); return 0; });
        t("vector asIterator", () -> v.elements().asIterator().next());
        t("properties", () -> new Properties().elements().nextElement());
        t("properties names", () -> new Properties().propertyNames().nextElement());
        t("properties keys", () -> new Properties().keySet().iterator().next());
        t("properties remove", () -> { new Properties().keySet().iterator().remove(); return 0; });
        t("empty enumeration", () -> Collections.emptyEnumeration().nextElement());
        t("enumeration", () -> Collections.enumeration(new ArrayList<>()).nextElement());
        t("tokenizer", () -> new StringTokenizer("").nextToken());
        Properties held = new Properties();
        held.setProperty("k", "v");
        t("held properties", () -> { Enumeration<Object> e = held.elements(); e.nextElement(); return e.nextElement(); });
        t("held properties names", () -> { Enumeration<?> e = held.propertyNames(); e.nextElement(); return e.nextElement(); });
        t("held properties keys", () -> { Iterator<Object> e = held.keySet().iterator(); e.next(); return e.next(); });
        t("held properties remove", () -> { held.keySet().iterator().remove(); return 0; });
        t("held properties changed", () -> { Iterator<Object> e = held.keySet().iterator(); held.setProperty("k2", "v"); return e.next(); });
        t("none properties changed", () -> { Properties p = new Properties(); Iterator<Object> e = p.keySet().iterator(); p.setProperty("k2", "v"); return e.next(); });
    }
}
