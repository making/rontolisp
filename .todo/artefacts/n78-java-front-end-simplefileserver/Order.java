// Written here (.kb/java-frontend-provenance.md): the order a JDK's Headers keeps its
// names in, made empty, made from a map and copied by Headers.of, against a HashMap's.
import com.sun.net.httpserver.Headers;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class Order {
    public static void main(String[] args) {
        String[] names = { "Location", "Content-length", "Date", "Last-modified", "Content-type", "Connection", "Host", "X-a" };
        Headers made = new Headers();
        HashMap<String, List<String>> plain = new HashMap<>();
        for (String name : names) {
            made.add(name, "v");
            plain.put(name, List.of("v"));
        }
        System.out.println("new Headers():  " + made.keySet());
        System.out.println("new HashMap():  " + plain.keySet());
        System.out.println("HashMap(32):    " + new HashMap<String, List<String>>(32) {{ for (String n : names) put(n, List.of("v")); }}.keySet());
        System.out.println("new Headers(m): " + new Headers(Map.copyOf(plain)).keySet());
        System.out.println("Headers.of(m):  " + Headers.of(plain).keySet());
    }
}
