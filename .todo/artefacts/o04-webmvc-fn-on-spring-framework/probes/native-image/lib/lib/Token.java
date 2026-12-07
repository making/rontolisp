package lib;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;

public abstract class Token<T> {
    private final Type type;

    protected Token() {
        Type superclass = getClass().getGenericSuperclass();
        this.type = superclass instanceof ParameterizedType p ? p.getActualTypeArguments()[0] : superclass;
    }

    public Type type() {
        return this.type;
    }
}
