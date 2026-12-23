import java.util.*;
import java.util.function.*;
import java.util.stream.*;

public class Imm {

    interface Act {
        Object run() throws Exception;
    }

    static void ask(String what, Act act) {
        String said;
        try {
            Object o = act.run();
            said = String.valueOf(o);
        }
        catch (Throwable t) {
            said = t.getClass().getName() + ": " + t.getMessage() + (t.getCause() == null ? "" : " / " + t.getCause());
        }
        System.out.println(what + " -> " + said);
    }

    static void list(String name, Supplier<List<String>> make) {
        List<String> l = make.get();
        int n = l.size();
        ask(name + ".get(-1)", () -> make.get().get(-1));
        ask(name + ".get(n)", () -> make.get().get(n));
        ask(name + ".get(n+3)", () -> make.get().get(n + 3));
        ask(name + ".listIterator(-1)", () -> make.get().listIterator(-1) == null);
        ask(name + ".listIterator(n+1)", () -> make.get().listIterator(n + 1) == null);
        ask(name + ".iterator past", () -> {
            Iterator<String> i = make.get().iterator();
            for (int k = 0; k < n; k++) {
                i.next();
            }
            return i.next();
        });
        ask(name + ".listIterator past", () -> {
            Iterator<String> i = make.get().listIterator(n);
            return i.next();
        });
        ask(name + ".listIterator before", () -> make.get().listIterator().previous());
        ask(name + ".iterator remove before", () -> {
            make.get().iterator().remove();
            return "done";
        });
        ask(name + ".iterator remove after", () -> {
            Iterator<String> i = make.get().iterator();
            i.next();
            i.remove();
            return "done";
        });
        ask(name + ".listIterator remove before", () -> {
            make.get().listIterator().remove();
            return "done";
        });
        ask(name + ".listIterator remove after", () -> {
            ListIterator<String> i = make.get().listIterator();
            i.next();
            i.remove();
            return "done";
        });
        ask(name + ".listIterator set before", () -> {
            make.get().listIterator().set("x");
            return "done";
        });
        ask(name + ".listIterator set after", () -> {
            ListIterator<String> i = make.get().listIterator();
            i.next();
            i.set("x");
            return "done";
        });
        ask(name + ".listIterator add", () -> {
            make.get().listIterator().add("x");
            return "done";
        });
        ask(name + ".contains(null)", () -> make.get().contains(null));
        ask(name + ".indexOf(null)", () -> make.get().indexOf(null));
        ask(name + ".lastIndexOf(null)", () -> make.get().lastIndexOf(null));
        ask(name + ".containsAll([null])", () -> make.get().containsAll(Arrays.asList((Object) null)));
        ask(name + ".containsAll(null)", () -> make.get().containsAll(null));
        ask(name + ".remove(absent)", () -> make.get().remove("absent"));
        ask(name + ".remove(a)", () -> make.get().remove("a"));
        ask(name + ".remove(0)", () -> make.get().remove(0));
        ask(name + ".remove(-1)", () -> make.get().remove(-1));
        ask(name + ".removeIf(false)", () -> make.get().removeIf(x -> false));
        ask(name + ".removeIf(true)", () -> make.get().removeIf(x -> true));
        ask(name + ".removeAll([])", () -> make.get().removeAll(new ArrayList<>()));
        ask(name + ".removeAll([a])", () -> make.get().removeAll(Arrays.asList("a")));
        ask(name + ".retainAll([])", () -> make.get().retainAll(new ArrayList<>()));
        ask(name + ".retainAll(self)", () -> make.get().retainAll(make.get()));
        ask(name + ".clear()", () -> {
            make.get().clear();
            return "done";
        });
        ask(name + ".add", () -> make.get().add("x"));
        ask(name + ".add(0)", () -> {
            make.get().add(0, "x");
            return "done";
        });
        ask(name + ".addAll([])", () -> make.get().addAll(new ArrayList<>()));
        ask(name + ".addAll([x])", () -> make.get().addAll(Arrays.asList("x")));
        ask(name + ".addAll(0,[x])", () -> make.get().addAll(0, Arrays.asList("x")));
        ask(name + ".set(0)", () -> make.get().set(0, "x"));
        ask(name + ".set(n)", () -> make.get().set(n, "x"));
        ask(name + ".sort(null)", () -> {
            make.get().sort(null);
            return "done";
        });
        ask(name + ".replaceAll", () -> {
            make.get().replaceAll(x -> x);
            return "done";
        });
        ask(name + ".removeFirst", () -> make.get().removeFirst());
        ask(name + ".removeLast", () -> make.get().removeLast());
        ask(name + ".addFirst", () -> {
            make.get().addFirst("x");
            return "done";
        });
        ask(name + ".addLast", () -> {
            make.get().addLast("x");
            return "done";
        });
        ask(name + ".getFirst", () -> make.get().getFirst());
        ask(name + ".getLast", () -> make.get().getLast());
        ask(name + ".subList(0,n+1)", () -> make.get().subList(0, n + 1));
        ask(name + ".subList(0,n).get(n)", () -> make.get().subList(0, n).get(n));
        ask(name + ".subList iterator past", () -> {
            Iterator<String> i = make.get().subList(0, n).iterator();
            for (int k = 0; k < n; k++) {
                i.next();
            }
            return i.next();
        });
        ask(name + ".subList iterator remove before", () -> {
            make.get().subList(0, n).iterator().remove();
            return "done";
        });
        ask(name + ".reversed().get(n)", () -> make.get().reversed().get(n));
        ask(name + ".reversed() iterator past", () -> {
            Iterator<String> i = make.get().reversed().iterator();
            for (int k = 0; k < n; k++) {
                i.next();
            }
            return i.next();
        });
        ask(name + ".reversed() iterator remove before", () -> {
            make.get().reversed().iterator().remove();
            return "done";
        });
        ask(name + ".toArray(null)", () -> make.get().toArray((String[]) null) == null);
        ask(name + " class", () -> make.get().equals(null) + " " + make.get().equals(make.get()));
    }

    static class Mine extends AbstractList<String> {
        final String[] held;

        Mine(String... held) {
            this.held = held;
        }

        public int size() {
            return held.length;
        }

        public String get(int i) {
            return held[i];
        }
    }

    public static void main(String[] args) {
        list("of0", () -> List.of());
        list("of1", () -> List.of("a"));
        list("of2", () -> List.of("a", "b"));
        list("of3", () -> List.of("a", "b", "c"));
        list("copyOf1", () -> List.copyOf(Arrays.asList("a")));
        list("copyOf2", () -> List.copyOf(new ArrayList<>(Arrays.asList("a", "b"))));
        list("copyOf3", () -> List.copyOf(new ArrayList<>(Arrays.asList("a", "b", "c"))));
        list("toList0", () -> Stream.<String>empty().toList());
        list("toList1", () -> Stream.of("a").toList());
        list("toList2", () -> Stream.of("a", "b").toList());
        list("toList3", () -> Stream.of("a", "b", "c").toList());
        list("unmod1", () -> Stream.of("a").collect(Collectors.toUnmodifiableList()));
        list("asList1", () -> Arrays.asList("a"));
        list("asList3", () -> Arrays.asList("a", "b", "c"));
        list("empty", () -> Collections.emptyList());
        list("singleton", () -> Collections.singletonList("a"));
        list("nCopies", () -> Collections.nCopies(3, "a"));
        list("unmodifiable", () -> Collections.unmodifiableList(new ArrayList<>(Arrays.asList("a", "b", "c"))));
        list("mine", () -> new Mine("a", "b", "c"));
        list("arrayList", () -> new ArrayList<>(Arrays.asList("a", "b", "c")));
        list("linkedList", () -> new LinkedList<>(Arrays.asList("a", "b", "c")));
        list("vector", () -> new Vector<>(Arrays.asList("a", "b", "c")));
    }
}
