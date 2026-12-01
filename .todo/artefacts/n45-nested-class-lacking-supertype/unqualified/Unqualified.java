// Which method an unqualified call means inside a class nested in a class loader, where
// the class around the loader declares a method of the same name: the innermost class of
// which a method of the name is a member, inherited from the JDK's ClassLoader.
public class Unqualified {

    static void resolveClass(Class<?> type) {
        System.out.println("the outer class's resolveClass");
    }

    static class Loader extends ClassLoader {

        class Linking {

            String link(Class<?> type) {
                resolveClass(type);
                return "linked by " + getClass().getName();
            }

        }

    }

    public static void main(String[] args) {
        System.out.println(new Loader().new Linking().link(String.class));
    }

}
