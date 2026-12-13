import java.io.Serializable;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.GenericDeclaration;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.util.TreeSet;

public class Listing {

    interface Shape {

        double area();

        default String describe() {
            return "shape";
        }
    }

    static class Square implements Shape {

        public double area() {
            return 1;
        }

        void hidden() {
        }
    }

    static String count(java.util.concurrent.Callable<Object[]> listed) {
        try {
            return String.valueOf(listed.call().length);
        }
        catch (Throwable e) {
            return e.getClass().getSimpleName();
        }
    }

    static void tell(Class<?> type) {
        System.out.println(type.getName() + ": declaredMethods=" + count(type::getDeclaredMethods) + " methods="
                + count(type::getMethods) + " declaredFields=" + count(type::getDeclaredFields) + " fields="
                + count(type::getFields) + " declaredConstructors=" + count(type::getDeclaredConstructors)
                + " constructors=" + count(type::getConstructors));
    }

    // a method found as a framework finds one: the class's declared methods, the public
    // methods of its interfaces, then the class above
    static String find(Class<?> type, String name) {
        try {
            for (Class<?> searched = type; searched != null; searched = searched.getSuperclass()) {
                for (Method method : searched.getDeclaredMethods()) {
                    if (method.getName().equals(name)) {
                        return "found in " + searched.getName();
                    }
                }
                for (Class<?> implemented : searched.getInterfaces()) {
                    for (Method method : implemented.getMethods()) {
                        if (method.getName().equals(name)) {
                            return "found in " + implemented.getName();
                        }
                    }
                }
            }
            return "not found";
        }
        catch (Throwable e) {
            return e.getClass().getSimpleName();
        }
    }

    public static void main(String[] args) {
        Class<?>[] types = { Class.class, GenericDeclaration.class, Type.class, AnnotatedElement.class, Serializable.class,
                Object.class, String.class, Runnable.class, Comparable.class, Square.class, Shape.class };
        for (Class<?> type : types) {
            tell(type);
        }
        System.out.println("getModule: " + find(Class.class, "getModule") + ", isRecord: " + find(Class.class, "isRecord")
                + ", nothing: " + find(Class.class, "nothing") + ", length: " + find(String.class, "length")
                + ", area: " + find(Square.class, "area") + ", describe: " + find(Square.class, "describe"));
        TreeSet<String> names = new TreeSet<>();
        try {
            for (Method method : GenericDeclaration.class.getMethods()) {
                names.add(method.getName());
            }
        }
        catch (Throwable e) {
            names.add(e.getClass().getSimpleName());
        }
        System.out.println("GenericDeclaration: " + names);
    }
}
