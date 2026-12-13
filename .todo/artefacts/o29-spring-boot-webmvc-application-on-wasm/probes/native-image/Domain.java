import java.net.URL;
import java.security.CodeSource;
import java.security.ProtectionDomain;

public class Domain {

    static class Nested {
    }

    static void tell(String label, Class<?> type) {
        ProtectionDomain domain = type.getProtectionDomain();
        CodeSource source = domain == null ? null : domain.getCodeSource();
        URL location = source == null ? null : source.getLocation();
        System.out.println(label + ": domain=" + (domain != null) + " source=" + (source != null) + " location="
                + (location == null ? "null" : location.getProtocol() + " " + (location.getPath().endsWith("/") ? "directory" : location.getPath().substring(location.getPath().lastIndexOf('.'))))
                + " loader=" + (domain == null ? "-" : String.valueOf(domain.getClassLoader() == type.getClassLoader()))
                + " principals=" + (domain == null ? "-" : String.valueOf(domain.getPrincipals().length))
                + " permissions=" + (domain == null ? "-" : String.valueOf(domain.getPermissions() != null))
                + " same=" + (domain == type.getProtectionDomain()));
    }

    public static void main(String[] args) {
        tell("main", Domain.class);
        tell("nested", Nested.class);
        tell("string", String.class);
        tell("array", Domain[].class);
        tell("int", int.class);
        Runnable lambda = () -> { };
        tell("lambda", lambda.getClass());
        System.out.println("shared: " + (Domain.class.getProtectionDomain() == Nested.class.getProtectionDomain()) + " "
                + (Domain.class.getProtectionDomain() == String.class.getProtectionDomain()));
    }
}
