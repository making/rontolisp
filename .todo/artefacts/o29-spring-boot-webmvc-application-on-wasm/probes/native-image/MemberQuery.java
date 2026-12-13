import java.io.Console;
import java.io.Reader;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.SortedSet;

public class MemberQuery {

    static String has(Class<?> type, String name, Class<?>... parameters) {
        try {
            Method method = type.getMethod(name, parameters);
            return "found " + method.getName();
        }
        catch (Throwable e) {
            return e.getClass().getName();
        }
    }

    static String declared(Class<?> type, String name, Class<?>... parameters) {
        try {
            return "found " + type.getDeclaredMethod(name, parameters).getName();
        }
        catch (Throwable e) {
            return e.getClass().getName();
        }
    }

    static String all(Class<?> type) {
        try {
            return type.getMethods().length > 0 ? "some" : "none";
        }
        catch (Throwable e) {
            return e.getClass().getName();
        }
    }

    public static void main(String[] args) {
        Class<?>[] types = { Console.class, Duration.class, Reader.class, SortedSet.class, MemberQuery.class };
        String[] names = { "charset", "isPositive", "readAllLines", "getFirst", "has", "nope" };
        for (Class<?> type : types) {
            StringBuilder line = new StringBuilder(type.getName()).append(':');
            for (String name : names) {
                line.append(' ').append(name).append('=').append(has(type, name)).append('/').append(declared(type, name));
            }
            line.append(" getMethods=").append(all(type));
            System.out.println(line);
        }
        System.out.println(has(Reader.class, "of", CharSequence.class) + " " + has(String.class, "isBlank"));
    }
}
