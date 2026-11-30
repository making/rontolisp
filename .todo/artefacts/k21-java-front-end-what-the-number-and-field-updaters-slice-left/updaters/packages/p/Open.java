package p;

// The class through which another package names Hidden2.
public class Open {
    public static Class<?> hidden2() {
        return Hidden2.type();
    }
}
