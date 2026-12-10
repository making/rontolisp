package q;

public class Other {

    interface Hidden {
        String other();
    }

    public static Class<?> hidden() {
        return Hidden.class;
    }
}
