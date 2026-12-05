import java.util.ArrayList;
import java.util.List;

public class Hello {
    public static void main(String[] args) {
        List<String> words = new ArrayList<>();
        words.add("hello");
        System.out.println(String.join(" ", words) + " " + words.size());
    }
}
