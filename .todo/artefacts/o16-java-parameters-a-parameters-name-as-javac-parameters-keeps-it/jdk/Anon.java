import java.lang.reflect.*;
import java.util.*;

public class Anon {
    class Inner { Inner(int count) { } class Third { class Fourth { Fourth() { } } } }
    static void show(String label, Executable executable) {
        StringBuilder written = new StringBuilder(label);
        for (Parameter parameter : executable.getParameters()) {
            written.append(" [").append(parameter).append(' ').append(parameter.isNamePresent())
                .append(' ').append(parameter.getModifiers()).append(']');
        }
        System.out.println(written);
    }
    void instance() {
        Object outerGiven = new Anon().new Inner(3) { };
        for (Constructor<?> c : outerGiven.getClass().getDeclaredConstructors()) show("outerGiven", c);
        Object anonInner = new Inner(4) { };
        for (Constructor<?> c : anonInner.getClass().getDeclaredConstructors()) show("anonInner", c);
        class LocalInner { class InLocal { InLocal(int k) { } } }
        for (Constructor<?> c : LocalInner.InLocal.class.getDeclaredConstructors()) show("InLocal", c);
    }
    public static void main(String[] args) throws Exception {
        Object thread = new Thread("t") { };
        for (Constructor<?> c : thread.getClass().getDeclaredConstructors()) show("thread", c);
        Object list = new ArrayList<String>(5) { };
        for (Constructor<?> c : list.getClass().getDeclaredConstructors()) show("list", c);
        Object map = new HashMap<String, String>(5, 0.5f) { };
        for (Constructor<?> c : map.getClass().getDeclaredConstructors()) show("map", c);
        new Anon().instance();
        for (Constructor<?> c : Inner.Third.Fourth.class.getDeclaredConstructors()) show("Fourth", c);
        for (Constructor<?> c : Inner.Third.class.getDeclaredConstructors()) show("Third", c);
    }
}
