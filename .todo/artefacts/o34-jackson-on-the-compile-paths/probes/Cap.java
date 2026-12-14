import java.util.EnumSet;

public class Cap {

    enum Color { RED, GREEN }

    static String kind(Enum<?> constant) {
        return "constant " + constant.name();
    }

    static String kind(Object value) {
        return "object";
    }

    public static void main(String[] args) {
        EnumSet<?> some = EnumSet.of(Color.GREEN);
        System.out.println(kind(some.iterator().next()));
        var first = some.iterator().next();
        System.out.println(kind(first) + " " + first.ordinal());
    }

}
