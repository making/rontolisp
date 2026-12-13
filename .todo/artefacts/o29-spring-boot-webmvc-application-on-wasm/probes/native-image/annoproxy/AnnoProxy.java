import java.lang.annotation.Annotation;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/**
 * Which lists of one annotation interface have a proxy class with no metadata: a framework
 * synthesizing an annotation makes a proxy of a list it computes
 * (Proxy.newProxyInstance(loader, new Class<?>[] { type }, handler)).
 */
public class AnnoProxy {

    @Retention(RetentionPolicy.RUNTIME)
    @interface OnClass {
        String value() default "c";
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface OnMethod {
        String value() default "m";
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface OnParameter {
        String value() default "p";
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface OnField {
        String value() default "f";
    }

    /** Carried by an annotation interface alone. */
    @Retention(RetentionPolicy.RUNTIME)
    @interface Meta {
        String value() default "meta";
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface Composed {
    }

    /** Carried by nothing: its class object is all the program has of it. */
    @Retention(RetentionPolicy.RUNTIME)
    @interface Unused {
        String value() default "u";
    }

    /** Carried by a class the program never names. */
    @Retention(RetentionPolicy.RUNTIME)
    @interface OnUnreached {
    }

    /** Carried by a class the program names, whose annotations it never reads. */
    @Retention(RetentionPolicy.RUNTIME)
    @interface NeverRead {
    }

    /** Carried, but kept in the class file alone. */
    @Retention(RetentionPolicy.CLASS)
    @interface InClassFile {
    }

    /** An element of another annotation, carried by no declaration itself. */
    @Retention(RetentionPolicy.RUNTIME)
    @interface Nested {
        String value() default "n";
    }

    @Retention(RetentionPolicy.RUNTIME)
    @interface Nesting {
        Nested inner() default @Nested;
    }

    @OnClass
    @Composed
    @InClassFile
    @Nesting
    static class Carrier {

        @OnField
        int field;

        @OnMethod
        void method(@OnParameter String parameter) {
        }

    }

    @OnUnreached
    static class Unreached {
    }

    @NeverRead
    static class Silent {
    }

    interface Plain {
        String value();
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
            Object proxy = Proxy.newProxyInstance(AnnoProxy.class.getClassLoader(), list(), handler);
            StringBuilder names = new StringBuilder();
            for (Class<?> each : proxy.getClass().getInterfaces()) {
                names.append(names.isEmpty() ? "" : ", ").append(each.getSimpleName());
            }
            System.out.println(label + ": a proxy of [" + names + "]"
                    + (proxy instanceof Annotation annotation ? " annotation" : "")
                    + (types.length == 1 && types[0].isInstance(proxy) ? " instance" : ""));
        }
        catch (Throwable refused) {
            System.out.println(label + ": " + refused.getClass().getSimpleName());
        }
    }

    public static void main(String[] args) throws Exception {
        Carrier carrier = new Carrier();
        new Silent();
        // what the program reads of the carrier, as a framework does
        System.out.println("read: " + Carrier.class.getAnnotations().length + " "
                + Carrier.class.getDeclaredMethod("method", String.class).getAnnotations().length + " "
                + Carrier.class.getDeclaredMethod("method", String.class).getParameterAnnotations()[0].length + " "
                + Carrier.class.getDeclaredField("field").getAnnotations().length + " "
                + Composed.class.getAnnotations().length + " " + carrier.field);
        System.out.println("an annotation's class is a proxy class: "
                + Proxy.isProxyClass(Carrier.class.getAnnotation(OnClass.class).getClass()));
        ask("on a class", OnClass.class);
        ask("on a method", OnMethod.class);
        ask("on a parameter", OnParameter.class);
        ask("on a field", OnField.class);
        ask("on an annotation interface", Meta.class);
        ask("composed", Composed.class);
        ask("an element's type", Nested.class);
        ask("its annotation", Nesting.class);
        ask("carried by nothing", Unused.class);
        ask("on a class never named", OnUnreached.class);
        ask("on a class never read", NeverRead.class);
        ask("kept in the class file", InClassFile.class);
        ask("the JDK's Retention", Retention.class);
        ask("the JDK's Deprecated", Deprecated.class);
        ask("the JDK's FunctionalInterface", FunctionalInterface.class);
        ask("an interface that is no annotation", Plain.class);
        ask("an annotation and another", OnClass.class, java.io.Serializable.class);
        ask("two annotations", OnClass.class, OnMethod.class);
    }

}
