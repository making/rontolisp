import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;

public class ValueClasses {

    static void ask(String what, Callable<Object> q) {
        try {
            Object a = q.call();
            System.out.println("  " + what + ": " + (a instanceof Object[] arr ? Arrays.toString(arr) : a));
        }
        catch (Throwable ex) {
            System.out.println("  " + what + ": " + ex);
        }
    }

    static void show(String label, Object value) {
        Class<?> c = value.getClass();
        System.out.println(label + ": " + c.getName());
        ask("modifiers", () -> Modifier.toString(c.getModifiers()) + " 0x" + Integer.toHexString(c.getModifiers()));
        ask("superclass", () -> c.getSuperclass());
        ask("interfaces", () -> c.getInterfaces());
        ask("generic superclass", () -> c.getGenericSuperclass());
        ask("generic interfaces", () -> c.getGenericInterfaces());
        ask("type parameters", () -> c.getTypeParameters());
        ask("enclosing", () -> c.getEnclosingClass());
        ask("declaring", () -> c.getDeclaringClass());
        ask("declared annotations", () -> c.getDeclaredAnnotations().length);
        ask("annotations", () -> c.getAnnotations().length);
        ask("member class", () -> c.isMemberClass());
        ask("record", () -> c.isRecord());
    }

    public static void main(String[] args) {
        show("List.of(a)", List.of("a"));
        show("List.of(a,b,c)", List.of("a", "b", "c"));
        show("Map.of(k,v)", Map.of("k", "v"));
        show("Set.of(a)", Set.of("a"));
        show("emptyList", Collections.emptyList());
        show("unmodifiableList", Collections.unmodifiableList(new java.util.ArrayList<>()));
        show("asList", Arrays.asList("a"));
        show("keySet", new HashMap<>().keySet());
        show("values", new LinkedHashMap<>().values());
    }

}
