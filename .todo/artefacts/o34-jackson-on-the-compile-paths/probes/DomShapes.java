// The shape of org.w3c.dom's Node and Document as a JDK 25 answers it: modifiers,
// superinterfaces, the public fields and their values, the count of the methods each
// declares.
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Comparator;

public class DomShapes {

    static void show(Class<?> type) throws IllegalAccessException {
        System.out.println(type.getName() + ": " + Modifier.toString(type.getModifiers()) + ", extends "
                + Arrays.toString(type.getInterfaces()) + ", " + type.getDeclaredMethods().length + " methods");
        Field[] fields = type.getDeclaredFields();
        Arrays.sort(fields, Comparator.comparing(Field::getName));
        for (Field field : fields) {
            System.out.println("  " + Modifier.toString(field.getModifiers()) + " " + field.getType() + " "
                    + field.getName() + " = " + field.get(null));
        }
    }

    public static void main(String[] args) throws IllegalAccessException {
        show(org.w3c.dom.Node.class);
        show(org.w3c.dom.Document.class);
        System.out.println(org.w3c.dom.Node.class.isAssignableFrom(String.class) + " "
                + org.w3c.dom.Node.class.isAssignableFrom(org.w3c.dom.Document.class) + " "
                + org.w3c.dom.Node.class.getModule().getName());
    }

}
