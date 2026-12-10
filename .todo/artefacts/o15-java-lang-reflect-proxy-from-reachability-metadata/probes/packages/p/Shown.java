package p;

// A public class handing out an interface that is not public, and a public interface nested
// in a class that is not.
public class Shown {

    interface Hidden {
        String hidden();
    }

    public static Class<?> hidden() {
        return Hidden.class;
    }

    public static Class<?> nested() {
        return Inside.Open.class;
    }
}

class Inside {

    public interface Open {
        String open();
    }
}
