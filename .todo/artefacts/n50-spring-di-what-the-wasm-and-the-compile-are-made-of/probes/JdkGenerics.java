import java.lang.reflect.Constructor;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// What a JDK answers of the generic types of members of its own classes the spec case
// a-class-is-a-value prints: a member class's owner, an array of a type variable, a type
// variable thrown, a constructor's wildcard of a lower bound.
public class JdkGenerics {

    static String typeKind(Type type) {
        if (type == null) {
            return "none";
        }
        String kind = type instanceof Class ? "class" : type instanceof ParameterizedType ? "parameterized"
                : type instanceof TypeVariable ? "variable" : type instanceof WildcardType ? "wildcard"
                        : type instanceof GenericArrayType ? "array" : "?";
        return kind + " " + type.getTypeName();
    }

    static String typeKinds(Type[] types) {
        List<String> each = new ArrayList<>();
        for (Type type : types) {
            each.add(typeKind(type));
        }
        return each.toString();
    }

    public static void main(String[] args) throws Exception {
        Method entries = Map.class.getMethod("entrySet");
        Method toArray = java.util.Collection.class.getMethod("toArray", Object[].class);
        Method orElseThrow = java.util.Optional.class.getMethod("orElseThrow", java.util.function.Supplier.class);
        Constructor<?> sorted = java.util.TreeMap.class.getConstructor(java.util.Comparator.class);
        Type entryOfMap = ((ParameterizedType) entries.getGenericReturnType()).getActualTypeArguments()[0];
        System.out.println(entries.toGenericString() + " " + typeKind(((ParameterizedType) entryOfMap).getOwnerType()) + " / "
                + typeKind(toArray.getGenericReturnType()) + " / " + orElseThrow.toGenericString() + " "
                + typeKinds(orElseThrow.getGenericExceptionTypes()) + " / " + sorted.toGenericString() + " "
                + typeKinds(sorted.getGenericParameterTypes()));
    }
}
