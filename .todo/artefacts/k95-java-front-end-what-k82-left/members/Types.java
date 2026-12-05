import java.util.*;

public class Types {
    public static void main(String[] args) {
        Class<?>[] types = {Integer.TYPE, Long.TYPE, Short.TYPE, Byte.TYPE, Character.TYPE,
            Boolean.TYPE, Float.TYPE, Double.TYPE, Void.TYPE};
        for (Class<?> c : types) {
            System.out.println(c + " " + c.getName() + " " + c.isPrimitive() + " " + (c == int.class) + " " + c.getSimpleName());
        }
        Class<Integer> boxed = Integer.TYPE;
        System.out.println(boxed == int.class ? "same" : "other");
        System.out.println(Locale.PRIVATE_USE_EXTENSION + " " + Locale.UNICODE_LOCALE_EXTENSION + " "
            + Locale.forLanguageTag("en-u-ca-japanese-x-lvariant-a").getExtension(Locale.UNICODE_LOCALE_EXTENSION)
            + " " + Locale.forLanguageTag("en-x-private").getExtension(Locale.PRIVATE_USE_EXTENSION));
    }
}
