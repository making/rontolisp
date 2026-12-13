import java.lang.annotation.Annotation;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/**
 * As AnnoProxy, of annotations on members nothing reflects over: a method the program calls,
 * one it never calls, a field it reads, one it never reads, a constructor, a parameter of
 * each, a nested class nothing names, an interface a class implements, a record component,
 * an enum constant, a type use.
 */
public class AnnoProxy2 {

    @Retention(RetentionPolicy.RUNTIME)
    @interface OnCalled {
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface OnCalledParameter {
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface OnNeverCalled {
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface OnNeverCalledParameter {
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface OnReadField {
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface OnUnreadField {
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface OnConstructor {
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface OnNestedUnnamed {
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface OnInterface {
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface OnComponent {
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface OnConstant {
    }

    @Retention(RetentionPolicy.RUNTIME)
    @java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE)
    @interface OnTypeUse {
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface OnSuperclass {
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface OnAbstractMethod {
    }

    @OnInterface
    interface Face {
        @OnAbstractMethod
        String face();
    }

    @OnSuperclass
    static class Above {
    }

    static class Quiet extends Above implements Face {

        @OnReadField
        int read = 1;

        @OnUnreadField
        int unread = 2;

        @OnConstructor
        Quiet() {
        }

        @OnCalled
        String called(@OnCalledParameter String given) {
            return given;
        }

        @OnNeverCalled
        String neverCalled(@OnNeverCalledParameter String given) {
            return given;
        }

        public String face() {
            return "face";
        }

        List<@OnTypeUse String> typed() {
            return List.of();
        }

        @OnNestedUnnamed
        static class Unnamed {
        }

    }

    record Point(@OnComponent int x) {
    }

    enum Colour {
        @OnConstant
        RED
    }

    static final List<Class<?>> ASKED = new ArrayList<>();

    static Class<?>[] list() {
        return ASKED.toArray(new Class<?>[0]);
    }

    static void ask(String label, Class<?>... types) {
        ASKED.clear();
        ASKED.addAll(List.of(types));
        InvocationHandler handler = (Object proxy, Method method, Object[] arguments) -> method.getName();
        try {
            Object proxy = Proxy.newProxyInstance(AnnoProxy2.class.getClassLoader(), list(), handler);
            System.out.println(label + ": a proxy" + (proxy instanceof Annotation ? " annotation" : ""));
        }
        catch (Throwable refused) {
            System.out.println(label + ": " + refused.getClass().getSimpleName());
        }
    }

    public static void main(String[] args) throws Exception {
        Quiet quiet = new Quiet();
        System.out.println(quiet.called("called") + " " + quiet.read + " " + quiet.face() + " " + quiet.typed().size()
                + " " + new Point(3).x() + " " + Colour.RED);
        ask("on a method called", OnCalled.class);
        ask("on its parameter", OnCalledParameter.class);
        ask("on a method never called", OnNeverCalled.class);
        ask("on its parameter", OnNeverCalledParameter.class);
        ask("on a field read", OnReadField.class);
        ask("on a field never read", OnUnreadField.class);
        ask("on a constructor called", OnConstructor.class);
        ask("on a nested class nothing names", OnNestedUnnamed.class);
        ask("on an interface implemented", OnInterface.class);
        ask("on its abstract method", OnAbstractMethod.class);
        ask("on the class above", OnSuperclass.class);
        ask("on a record component", OnComponent.class);
        ask("on an enum constant", OnConstant.class);
        ask("on a type use", OnTypeUse.class);
    }

}
