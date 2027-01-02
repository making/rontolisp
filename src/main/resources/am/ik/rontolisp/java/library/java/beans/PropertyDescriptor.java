// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.beans;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Objects;
import rontolisp.internal.Cold;

// As a JDK 25 answers (probed):
// - the constructor of methods sets the name, then calls setReadMethod and setWriteMethod,
//   which a subclass may override; setWriteMethod reads the read method by getReadMethod;
// - the property's type is the read method's, or the write method's parameter where that is
//   the read method's type or above it (else a mismatch); getPropertyType makes it from
//   getReadMethod and getWriteMethod where no setter has;
// - the constructors of names keep the names and ask getReadMethod and getWriteMethod, which
//   look a method up among the class's public ones (static ones too) where none is set and
//   hand it to the setter: the read method by its name, else by "get" and the capitalized
//   property name; the write method by its name and the property's type (the read method's
//   where none is known yet), any one parameter where there is none. A setter forgets the
//   name. The property is bound where the class has a public
//   addPropertyChangeListener(PropertyChangeListener);
// - equals compares the methods, the type, the editor's class and the two flags, not the
//   name; toString reads the fields.
@Cold
public class PropertyDescriptor extends FeatureDescriptor {

    private Method readMethod;

    private Method writeMethod;

    private Class<?> propertyType;

    private Class<?> propertyEditorClass;

    private boolean bound;

    private boolean constrained;

    private Class<?> beanClass;

    private String readMethodName;

    private String writeMethodName;

    public PropertyDescriptor(String propertyName, Class<?> beanClass) throws IntrospectionException {
        this(propertyName, beanClass, accessor("is", propertyName), accessor("set", propertyName));
    }

    public PropertyDescriptor(String propertyName, Class<?> beanClass, String readMethodName,
            String writeMethodName) throws IntrospectionException {
        if (beanClass == null) {
            throw new IntrospectionException("Target Bean class is null");
        }
        named(propertyName);
        this.beanClass = beanClass;
        this.readMethodName = readMethodName;
        this.writeMethodName = writeMethodName;
        if (readMethodName != null && getReadMethod() == null) {
            throw new IntrospectionException("Method not found: " + readMethodName);
        }
        if (writeMethodName != null && getWriteMethod() == null) {
            throw new IntrospectionException("Method not found: " + writeMethodName);
        }
        this.bound = method(beanClass, "addPropertyChangeListener", 1, PropertyChangeListener.class) != null;
    }

    public PropertyDescriptor(String propertyName, Method readMethod, Method writeMethod)
            throws IntrospectionException {
        named(propertyName);
        setReadMethod(readMethod);
        setWriteMethod(writeMethod);
    }

    private void named(String propertyName) throws IntrospectionException {
        if (propertyName == null || propertyName.isEmpty()) {
            throw new IntrospectionException("bad property name");
        }
        setName(propertyName);
    }

    static String accessor(String prefix, String propertyName) {
        return propertyName == null || propertyName.isEmpty() ? null : prefix + capitalize(propertyName);
    }

    // a public method of the class by its name and count of parameters, the last of them of
    // the type given where one is, the first an int where there are two
    static Method method(Class<?> type, String name, int count, Class<?> last) {
        for (Method method : type.getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == count
                    && (last == null || method.getParameterTypes()[count - 1] == last)
                    && (count < 2 || method.getParameterTypes()[0] == int.class)) {
                return method;
            }
        }
        return null;
    }

    public synchronized Class<?> getPropertyType() {
        if (propertyType == null) {
            try {
                propertyType = typeOf(getReadMethod(), getWriteMethod());
            }
            catch (IntrospectionException ex) {
                return null;
            }
        }
        return propertyType;
    }

    public synchronized Method getReadMethod() {
        Method read = this.readMethod;
        if (read == null && readMethodName != null) {
            String fallback = "get" + capitalize(getName());
            read = method(beanClass, readMethodName, 0, null);
            if (read == null) {
                read = method(beanClass, fallback, 0, null);
            }
            if (read != null) {
                try {
                    setReadMethod(read);
                }
                catch (IntrospectionException ex) {
                    return null;
                }
            }
        }
        return read;
    }

    public synchronized void setReadMethod(Method readMethod) throws IntrospectionException {
        if (readMethod != null) {
            if (readMethod.getParameterCount() != 0) {
                throw new IntrospectionException("bad read method arg count: " + readMethod);
            }
            if (readMethod.getReturnType() == void.class) {
                throw new IntrospectionException("read method " + readMethod.getName() + " returns void");
            }
        }
        Class<?> type = typeOf(readMethod, this.writeMethod);
        this.readMethod = readMethod;
        this.readMethodName = null;
        this.propertyType = type;
    }

    public synchronized Method getWriteMethod() {
        Method write = this.writeMethod;
        if (write == null && writeMethodName != null) {
            Class<?> type = this.propertyType;
            if (type == null) {
                Method read = getReadMethod();
                type = read != null ? read.getReturnType() : null;
                this.propertyType = type;
            }
            write = method(beanClass, writeMethodName, 1, type);
            if (write != null) {
                try {
                    setWriteMethod(write);
                }
                catch (IntrospectionException ex) {
                    return null;
                }
            }
        }
        return write;
    }

    public synchronized void setWriteMethod(Method writeMethod) throws IntrospectionException {
        Method read = getReadMethod();
        if (writeMethod != null && writeMethod.getParameterCount() != 1) {
            throw new IntrospectionException("bad write method arg count: " + writeMethod);
        }
        Class<?> type = typeOf(read, writeMethod);
        this.writeMethod = writeMethod;
        this.writeMethodName = null;
        this.propertyType = type;
    }

    private static Class<?> typeOf(Method read, Method write) throws IntrospectionException {
        Class<?> readType = read != null ? read.getReturnType() : null;
        Class<?> writeType = write != null ? write.getParameterTypes()[0] : null;
        if (readType == null) {
            return writeType;
        }
        if (writeType == null) {
            return readType;
        }
        if (!writeType.isAssignableFrom(readType)) {
            throw new IntrospectionException("type mismatch between read and write methods");
        }
        return writeType;
    }

    public boolean isBound() {
        return bound;
    }

    public void setBound(boolean bound) {
        this.bound = bound;
    }

    public boolean isConstrained() {
        return constrained;
    }

    public void setConstrained(boolean constrained) {
        this.constrained = constrained;
    }

    public void setPropertyEditorClass(Class<?> propertyEditorClass) {
        this.propertyEditorClass = propertyEditorClass;
    }

    public Class<?> getPropertyEditorClass() {
        return propertyEditorClass;
    }

    // the editor's public constructor of an Object given the bean where it is not null, else
    // its public constructor of none; null where neither makes an editor
    public PropertyEditor createPropertyEditor(Object bean) {
        Class<?> type = getPropertyEditorClass();
        if (type == null || !PropertyEditor.class.isAssignableFrom(type)) {
            return null;
        }
        Object editor = null;
        if (bean != null) {
            editor = made(type, bean);
        }
        if (editor == null) {
            editor = made(type, null);
        }
        return (PropertyEditor) editor;
    }

    private static Object made(Class<?> type, Object bean) {
        try {
            if (bean != null) {
                Constructor<?> constructor = type.getConstructor(Object.class);
                return constructor.newInstance(bean);
            }
            return type.getConstructor().newInstance();
        }
        catch (Exception ex) {
            return null;
        }
    }

    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof PropertyDescriptor other)) {
            return false;
        }
        return Objects.equals(getReadMethod(), other.getReadMethod())
                && Objects.equals(getWriteMethod(), other.getWriteMethod())
                && getPropertyType() == other.getPropertyType()
                && this.propertyEditorClass == other.propertyEditorClass && this.bound == other.bound
                && this.constrained == other.constrained;
    }

    public int hashCode() {
        int result = 7;
        result = 37 * result + (getPropertyType() == null ? 0 : getPropertyType().hashCode());
        result = 37 * result + (getReadMethod() == null ? 0 : getReadMethod().hashCode());
        result = 37 * result + (getWriteMethod() == null ? 0 : getWriteMethod().hashCode());
        result = 37 * result + (propertyEditorClass == null ? 0 : propertyEditorClass.hashCode());
        result = 37 * result + (bound ? 1 : 0);
        result = 37 * result + (constrained ? 1 : 0);
        return 37 * result + Objects.hashCode(getName());
    }

    void descriptorText(StringBuilder text) {
        if (bound) {
            text.append("; bound");
        }
        if (constrained) {
            text.append("; constrained");
        }
        append(text, "propertyEditorClass", propertyEditorClass);
        append(text, "propertyType", propertyType);
        append(text, "readMethod", readMethod);
        append(text, "writeMethod", writeMethod);
    }
}
