package app;

import java.lang.reflect.AnnotatedType;
import java.util.Arrays;

import geo.Makers;
import geo.Systems;
import geo.Tag;

public class Main {

    static class Typed extends java.util.ArrayList<String> {
    }

    public static void main(String[] args) throws ReflectiveOperationException {
        Class<?> factory = Systems.Factory.class;
        Tag tag = factory.getAnnotation(Tag.class);
        Tag made = Systems.Factory.class.getMethod("get").getAnnotation(Tag.class);
        AnnotatedType above = Typed.class.getAnnotatedSuperclass();
        System.out.println(Makers.maker().get() + " " + Arrays.toString(tag.counts()) + " " + tag.type().getName() + " "
                + made.value() + " " + above.getType().getTypeName() + " " + factory.getSimpleName());
        try {
            System.out.println(Makers.outside());
        }
        catch (NoClassDefFoundError error) {
            System.out.println(error.getClass().getName() + " outside");
        }
    }
}
