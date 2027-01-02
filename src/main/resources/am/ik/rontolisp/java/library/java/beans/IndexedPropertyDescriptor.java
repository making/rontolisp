// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.beans;

import java.lang.reflect.Method;
import java.util.Objects;
import rontolisp.internal.Cold;

// As a JDK 25 answers (probed): the indexed type is the wider of the indexed read method's
// type and the indexed write method's value (else a mismatch), and the property's type, where
// there is one, an array of it. The constructor of names looks the indexed read method up by
// its name, else by "get" and the capitalized name, and the indexed write method by its name
// and the indexed type asked then; it keeps no indexed type unless asked for the write
// method, as toString shows until getIndexedPropertyType is asked.
@Cold
public class IndexedPropertyDescriptor extends PropertyDescriptor {

    private Method indexedReadMethod;

    private Method indexedWriteMethod;

    private Class<?> indexedPropertyType;

    public IndexedPropertyDescriptor(String propertyName, Class<?> beanClass) throws IntrospectionException {
        this(propertyName, beanClass, accessor("is", propertyName), accessor("set", propertyName),
                accessor("get", propertyName), accessor("set", propertyName));
    }

    public IndexedPropertyDescriptor(String propertyName, Class<?> beanClass, String readMethodName,
            String writeMethodName, String indexedReadMethodName, String indexedWriteMethodName)
            throws IntrospectionException {
        super(propertyName, beanClass, readMethodName, writeMethodName);
        if (indexedReadMethodName != null) {
            Method read = method(beanClass, indexedReadMethodName, 1, int.class);
            if (read == null) {
                read = method(beanClass, "get" + capitalize(getName()), 1, int.class);
            }
            if (read == null) {
                throw new IntrospectionException("Method not found: " + indexedReadMethodName);
            }
            this.indexedReadMethod = read;
        }
        if (indexedWriteMethodName != null) {
            Method write = method(beanClass, indexedWriteMethodName, 2, indexedType());
            if (write == null) {
                throw new IntrospectionException("Method not found: " + indexedWriteMethodName);
            }
            this.indexedWriteMethod = write;
        }
        nonIndexed(indexedTypeOf(this.indexedReadMethod, this.indexedWriteMethod));
    }

    public IndexedPropertyDescriptor(String propertyName, Method readMethod, Method writeMethod,
            Method indexedReadMethod, Method indexedWriteMethod) throws IntrospectionException {
        super(propertyName, readMethod, writeMethod);
        indexedRead(indexedReadMethod);
        indexedWrite(indexedWriteMethod);
    }

    public synchronized Method getIndexedReadMethod() {
        return indexedReadMethod;
    }

    public synchronized void setIndexedReadMethod(Method readMethod) throws IntrospectionException {
        indexedRead(readMethod);
    }

    // the constructor of methods calls no setter a subclass may override, as a JDK 25's
    private void indexedRead(Method readMethod) throws IntrospectionException {
        if (readMethod != null) {
            if (readMethod.getParameterCount() != 1) {
                throw new IntrospectionException("bad indexed read method arg count");
            }
            if (readMethod.getParameterTypes()[0] != int.class) {
                throw new IntrospectionException("non int index to indexed read method");
            }
            if (readMethod.getReturnType() == void.class) {
                throw new IntrospectionException("indexed read method returns void");
            }
        }
        Class<?> type = indexedTypeOf(readMethod, this.indexedWriteMethod);
        nonIndexed(type);
        this.indexedReadMethod = readMethod;
        this.indexedPropertyType = type;
    }

    public synchronized Method getIndexedWriteMethod() {
        return indexedWriteMethod;
    }

    public synchronized void setIndexedWriteMethod(Method writeMethod) throws IntrospectionException {
        indexedWrite(writeMethod);
    }

    private void indexedWrite(Method writeMethod) throws IntrospectionException {
        if (writeMethod != null) {
            if (writeMethod.getParameterCount() != 2) {
                throw new IntrospectionException("bad indexed write method arg count");
            }
            if (writeMethod.getParameterTypes()[0] != int.class) {
                throw new IntrospectionException("non int index to indexed write method");
            }
        }
        Class<?> type = indexedTypeOf(this.indexedReadMethod, writeMethod);
        nonIndexed(type);
        this.indexedWriteMethod = writeMethod;
        this.indexedPropertyType = type;
    }

    public synchronized Class<?> getIndexedPropertyType() {
        return indexedType();
    }

    private Class<?> indexedType() {
        if (indexedPropertyType == null) {
            try {
                indexedPropertyType = indexedTypeOf(this.indexedReadMethod, this.indexedWriteMethod);
            }
            catch (IntrospectionException ex) {
                return null;
            }
        }
        return indexedPropertyType;
    }

    private Class<?> indexedTypeOf(Method read, Method write) throws IntrospectionException {
        Class<?> readType = read != null ? read.getReturnType() : null;
        Class<?> writeType = write != null ? write.getParameterTypes()[1] : null;
        if (readType == null) {
            return writeType;
        }
        if (writeType == null) {
            return readType;
        }
        if (writeType.isAssignableFrom(readType)) {
            return writeType;
        }
        if (readType.isAssignableFrom(writeType)) {
            return readType;
        }
        throw new IntrospectionException(
                "type mismatch between indexed read and indexed write methods: " + getName());
    }

    private void nonIndexed(Class<?> indexedType) throws IntrospectionException {
        Class<?> type = getPropertyType();
        if (type != null && (!type.isArray() || type.getComponentType() != indexedType)) {
            throw new IntrospectionException("type mismatch between indexed and non-indexed methods: " + getName());
        }
    }

    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof IndexedPropertyDescriptor other)) {
            return false;
        }
        return Objects.equals(getIndexedReadMethod(), other.getIndexedReadMethod())
                && Objects.equals(getIndexedWriteMethod(), other.getIndexedWriteMethod())
                && getIndexedPropertyType() == other.getIndexedPropertyType() && super.equals(obj);
    }

    public int hashCode() {
        int result = super.hashCode();
        result = 37 * result + (indexedWriteMethod == null ? 0 : indexedWriteMethod.hashCode());
        result = 37 * result + (indexedReadMethod == null ? 0 : indexedReadMethod.hashCode());
        return 37 * result + (getIndexedPropertyType() == null ? 0 : getIndexedPropertyType().hashCode());
    }

    void descriptorText(StringBuilder text) {
        super.descriptorText(text);
        append(text, "indexedPropertyType", indexedPropertyType);
        append(text, "indexedReadMethod", indexedReadMethod);
        append(text, "indexedWriteMethod", indexedWriteMethod);
    }
}
