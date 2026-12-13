import java.io.Serializable;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

public class LambdaClass {

    interface Initializer<C extends CharSequence> {

        void initialize(C context);
    }

    @FunctionalInterface
    interface Aot<C extends CharSequence> extends Initializer<C> {

        static <C extends CharSequence> Aot<C> of(List<String> seen) {
            return context -> seen.add("aot " + context);
        }
    }

    static String names(Object[] values) {
        StringBuilder text = new StringBuilder("[");
        for (Object value : values) {
            String name = value instanceof Class<?> type ? type.getName() : String.valueOf(value);
            text.append(name.replaceAll("\\$\\$Lambda.*", "\\$\\$Lambda..")).append(' ');
        }
        return text.append(']').toString();
    }

    static void tell(String label, Object value) {
        Class<?> type = value.getClass();
        String name = type.getName();
        int cut = name.indexOf("$$Lambda");
        System.out.println(label + ": name=" + (cut < 0 ? name : name.substring(0, cut) + "$$Lambda..") + " simple="
                + type.getSimpleName().replaceAll("\\$\\$Lambda.*", "\\$\\$Lambda..") + " synthetic=" + type.isSynthetic()
                + " modifiers=" + Modifier.toString(type.getModifiers()) + " super=" + type.getSuperclass().getName()
                + " interfaces=" + names(type.getInterfaces()) + " generic=" + names(type.getGenericInterfaces())
                + " genericSuper=" + type.getGenericSuperclass() + " parameters=" + type.getTypeParameters().length
                + " interface=" + type.isInterface() + " anonymous=" + type.isAnonymousClass() + " local="
                + type.isLocalClass() + " member=" + type.isMemberClass() + " hidden=" + type.isHidden() + " enclosing="
                + type.getEnclosingClass() + " declaring=" + type.getDeclaringClass() + " annotations="
                + type.getAnnotations().length + " package=" + type.getPackageName() + " instance="
                + type.isInstance(value) + " assignable=" + Runnable.class.isAssignableFrom(type) + "/"
                + type.isAssignableFrom(type) + " array=" + type.isArray() + " enum=" + type.isEnum() + " record="
                + type.isRecord() + " primitive=" + type.isPrimitive());
    }

    static void members(String label, Object value) {
        Class<?> type = value.getClass();
        try {
            System.out.println(label + ": methods=" + type.getDeclaredMethods().length + " fields="
                    + type.getDeclaredFields().length + " constructors=" + type.getDeclaredConstructors().length
                    + " public=" + type.getMethods().length);
        }
        catch (Throwable e) {
            System.out.println(label + ": " + e.getClass().getName());
        }
    }

    public static void main(String[] args) {
        Runnable first = () -> { };
        Runnable second = () -> { };
        Runnable[] made = new Runnable[2];
        for (int i = 0; i < 2; i++) {
            made[i] = () -> { };
        }
        String captured = args.length + "";
        Supplier<String> capturing = () -> captured;
        Supplier<String> again = () -> captured;
        Function<String, Integer> reference = String::length;
        Function<String, Integer> sameReference = String::length;
        Aot<String> aot = Aot.of(new java.util.ArrayList<>());
        Runnable serializable = (Runnable & Serializable) () -> { };
        tell("runnable", first);
        tell("capturing", capturing);
        tell("reference", reference);
        tell("aot", aot);
        tell("serializable", serializable);
        System.out.println((first.getClass() == second.getClass()) + " " + (made[0].getClass() == made[1].getClass()) + " "
                + (made[0] == made[1]) + " " + (capturing.getClass() == again.getClass()) + " "
                + (reference.getClass() == sameReference.getClass()) + " " + first.getClass().equals(first.getClass())
                + " " + (first.getClass().hashCode() == first.getClass().hashCode()));
        System.out.println(first.getClass().getName().contains("$$Lambda") + " " + first.getClass().getName().startsWith("LambdaClass$$Lambda")
                + " " + aot.getClass().getName().startsWith("LambdaClass$Aot$$Lambda") + " "
                + first.toString().startsWith("LambdaClass$$Lambda") + " " + first.toString().contains("@"));
        members("runnable", first);
        members("aot", aot);
        System.out.println(Arrays.toString(Aot.class.getGenericInterfaces()) + " " + (aot instanceof Initializer) + " "
                + Initializer.class.isInstance(aot) + " " + Initializer.class.isAssignableFrom(aot.getClass()));
    }
}
