import java.util.Arrays;

public class Main {
    static void show(Class<?> c) {
        String sup;
        try {
            sup = String.valueOf(c.getGenericSuperclass());
        }
        catch (Throwable t) {
            sup = "threw " + t;
        }
        String ifs;
        try {
            ifs = Arrays.toString(c.getGenericInterfaces());
        }
        catch (Throwable t) {
            ifs = "threw " + t;
        }
        String tps;
        try {
            tps = Arrays.toString(c.getTypeParameters()) + (c.getTypeParameters().length > 0 ? " bounds " + Arrays.toString(c.getTypeParameters()[0].getBounds()) : "");
        }
        catch (Throwable t) {
            tps = "threw " + t;
        }
        String anns;
        try {
            anns = Arrays.toString(c.getAnnotations());
        }
        catch (Throwable t) {
            anns = "threw " + t;
        }
        System.out.println(c.getName() + " | " + sup + " | " + ifs + " | " + tps + " | " + anns);
    }

    public static void main(String[] args) {
        show(lib.Token.class);
        show(lib.Listener.class);
        show(lib.Annotated.class);
        show(lib.Base.class);
        show(lib.Sub.class);
        show(lib.Sub.TOKEN.getClass());
        System.out.println("token " + lib.Sub.TOKEN.type());
        new lib.Listener().accept("x");
        System.out.println(new lib.Annotated() != null);
        Object m = new java.util.HashMap<String, String>();
        show(m.getClass());
        show(System.getenv().getClass());
    }
}
