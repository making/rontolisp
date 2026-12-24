import java.io.*;
import java.util.*;
public class Out3 {
    public static void main(String[] args) throws Exception {
        // the reader of IO.readln() made while the first System.in is the standard input, at its end
        System.out.println(IO.readln());
        System.setIn(new ByteArrayInputStream("d\ne\n".getBytes()));
        System.out.println(IO.readln());
        System.out.println(System.in.read());
        System.setIn(null);
        try {
            new Scanner(System.in);
        }
        catch (NullPointerException e) {
            System.out.println(e.getMessage());
        }
        try {
            new InputStreamReader(System.in);
        }
        catch (NullPointerException e) {
            System.out.println(e.getMessage());
        }
    }
}
