import java.util.*;

public class EnvProbe {
    public static void main(String[] args) {
        Map<String, String> env = System.getenv();
        System.out.println("getenv class: " + env.getClass().getName());
        System.out.println("same at each call: " + (env == System.getenv()));
        System.out.println("unmodifiableMap class: " + Collections.unmodifiableMap(new HashMap<String, String>()).getClass().getName());
        System.out.println("getenv superclass: " + env.getClass().getSuperclass().getName());
        System.out.println("getenv interfaces: " + Arrays.toString(env.getClass().getInterfaces()));
        System.out.println("getenv simple name: " + env.getClass().getSimpleName());
        System.out.println("getenv annotations: " + env.getClass().getDeclaredAnnotations().length);
        try { env.get(null); System.out.println("get(null) ok"); } catch (RuntimeException e) { System.out.println("get(null): " + e.getClass().getName()); }
        try { env.get(1); System.out.println("get(1) ok"); } catch (RuntimeException e) { System.out.println("get(1): " + e.getClass().getName()); }
        try { env.containsKey(null); System.out.println("containsKey(null) ok"); } catch (RuntimeException e) { System.out.println("containsKey(null): " + e.getClass().getName()); }
        try { env.containsValue(1); System.out.println("containsValue(1) ok"); } catch (RuntimeException e) { System.out.println("containsValue(1): " + e.getClass().getName()); }
        try { env.put("A", "B"); System.out.println("put ok"); } catch (RuntimeException e) { System.out.println("put: " + e.getClass().getName()); }
        try { env.remove("NO_SUCH_VARIABLE_X"); System.out.println("remove absent ok"); } catch (RuntimeException e) { System.out.println("remove absent: " + e.getClass().getName()); }
        try { env.clear(); System.out.println("clear ok"); } catch (RuntimeException e) { System.out.println("clear: " + e.getClass().getName()); }
        try { env.entrySet().iterator().next().setValue("x"); System.out.println("setValue ok"); } catch (RuntimeException e) { System.out.println("setValue: " + e.getClass().getName()); }
        try { env.keySet().remove("NO_SUCH_VARIABLE_X"); System.out.println("keySet.remove absent ok"); } catch (RuntimeException e) { System.out.println("keySet.remove absent: " + e.getClass().getName()); }
        try { env.getOrDefault(null, "d"); System.out.println("getOrDefault(null) ok"); } catch (RuntimeException e) { System.out.println("getOrDefault(null): " + e.getClass().getName()); }
        System.out.println("equals copy: " + env.equals(new HashMap<>(env)));
        System.out.println("hashCode copy: " + (env.hashCode() == new HashMap<>(env).hashCode()));
    }
}
