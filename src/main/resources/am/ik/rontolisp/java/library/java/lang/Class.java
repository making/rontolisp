// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.lang;

import java.io.InputStream;
import java.io.Serializable;
import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.AnnotatedType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.GenericDeclaration;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import rontolisp.internal.Cold;

// The object standing for a class, an interface, an array type or a primitive type. The
// lowering makes one of each type a program has as a value -- a class literal or
// getClass() read as anything but a comparison with another or its name -- before
// anything of the program runs, with what the program asks of one: the classes above it
// where a member reads them, the test of an instance where isInstance or cast is
// reached, the constants where getEnumConstants is. Its members by reflection are the
// lowering's: of a class of the program, what its source declares; of a class of the JDK,
// what the JDK's reflection answers of it (the lowering's table of the JDK's members); the
// annotations of a class the program wrote and, by a name computed where the program
// runs, the classes an index of annotated classes lists (META-INF/annotations/<the
// annotation type>). The generic signatures, the annotations of the members and a
// record's components are the lowering's too, made where the program asks for them.
public final class Class<T> implements GenericDeclaration, Type, AnnotatedElement, Serializable {

    private final String name;

    private final String simpleName;

    // null where it is the name, empty for a local or an anonymous class, which has none
    private final String canonical;

    // 1 an interface, 2 an array type, 4 a primitive type, 8 an enum, 16 a record, 32 an
    // annotation interface where the program asks isAnnotation(); above the eight bits the
    // place among the class objects the lowering's tables over them test (0: none), which
    // they compare instead of the object. The class of an interface's lambdas, which the
    // lowering makes where the program first asks for it (JavaLowering.lambdaClasses),
    // has a bit above every place instead
    private final int kind;

    private final Class<?> superclass;

    // null where the program has no member reading them
    private final Class<?>[] interfaces;

    private final Class<?> component;

    // the function of one value answering whether it is an instance, or null (test0)
    private final Object test;

    // the function of no value answering an enum's constants, or null
    private final Object constants;

    // publicListed's and declaredListed's answers, each made at its first call: what a
    // lookup hands out is a copy of one of them, as a JDK hands out a new Method at each
    private Object[] publicMethods;

    private Object[] declaredMethods;

    @Cold
    Class(String name, String simpleName, String canonical, int kind, Class<?> superclass, Class<?>[] interfaces,
            Class<?> component, Object test, Object constants) {
        this.name = name;
        this.simpleName = simpleName;
        this.canonical = canonical;
        this.kind = kind;
        this.superclass = superclass;
        this.interfaces = interfaces;
        this.component = component;
        this.test = test;
        this.constants = constants;
    }

    // The class object at PLACE of a program making many on a target of one stack, made
    // where the program first asks for it (the lowering's %class-object) into MADE, the
    // objects by their places from 1, with the objects it names: once, and with no lock, for
    // nothing making one waits, so no other thread runs meanwhile. RECORDS holds a record a
    // place (JavaClassRecords); NAMES each object's name at its place, TESTS its test of an
    // instance at [place >> 8][place & 255] (null: none has one), CONSTANTS the constants of each
    // enum that has them. The records begin with the count of digits of a place and of an
    // offset, from '0', '1' where each object lists its interfaces, and the place of the
    // class most are under; then where each place's record ends among the records, then the
    // records. A record is a head of three digits of a base of 64 from '0' -- the kind's
    // eight bits; the class above (bits 8 and 9: none, a place written after the head, the
    // most common); the constants (bit 10); the simple name (bits 11 and 12: the name's last
    // characters, as many as a digit says, the component's and "[]", written); the canonical
    // name (bits 13 and 14: none, "", the name before the simple name and its '$' with a '.'
    // and the simple name, written) --, then that place, the count of the interfaces (a
    // digit) and their places, an array's component's place, the digit, the index of the
    // constants, and what is written of the names: the simple name, a space, the canonical
    // name. An object's kind is the head's with its place above the eight bits, which the
    // lowering's tables over the objects compare. The start-up image of a closed module
    // makes each object before its walk of the program (StartupImage's classObjects) and
    // takes it for the one a run makes: so this writes MADE alone, each call at its PLACE,
    // reads nothing else a run changes and hands the object to nothing but its caller.
    @Cold
    static Class<?> made(int place, Class<?>[] made, String records, String[] names, Object[][] tests,
            Object[] constants) {
        Class<?> known = made[place];
        if (known != null) {
            return known;
        }
        int width = records.charAt(0) - '0';
        int offsets = records.charAt(1) - '0';
        int lines = 3 + width + (made.length - 1) * offsets;
        int index = 3 + width + (place - 1) * offsets;
        int at = lines + (place > 1 ? number(records, index - offsets, offsets) : 0);
        int end = lines + number(records, index, offsets);
        int head = number(records, at, 3);
        at += 3;
        int above = head >> 8 & 3;
        Class<?> superclass = null;
        if (above != 0) {
            superclass = made(number(records, above == 2 ? 3 : at, width), made, records, names, tests, constants);
            at += above == 1 ? width : 0;
        }
        Class<?>[] interfaces = null;
        if (records.charAt(2) == '1') {
            interfaces = new Class<?>[records.charAt(at) - '0'];
            at++;
            for (int each = 0; each < interfaces.length; each++) {
                interfaces[each] = made(number(records, at, width), made, records, names, tests, constants);
                at += width;
            }
        }
        Class<?> component = null;
        if ((head & 2) != 0) {
            component = made(number(records, at, width), made, records, names, tests, constants);
            at += width;
        }
        String name = names[place];
        int rule = head >> 11 & 3;
        String simple = null;
        if (rule == 0) {
            simple = name.substring(name.length() - (records.charAt(at) - '0'));
            at++;
        }
        else if (rule == 1) {
            simple = component.simpleName + "[]";
        }
        Object enumConstants = null;
        if ((head & 1024) != 0) {
            enumConstants = constants[number(records, at, width)];
            at += width;
        }
        int written = head >> 13 & 3;
        if (rule == 2) {
            int space = written == 3 ? records.indexOf(' ', at) : end;
            simple = records.substring(at, space);
            at = space + 1;
        }
        String canonical = written == 0 ? null
                : written == 1 ? "" : written == 2 ? name.substring(0, name.length() - simple.length() - 1) + "." + simple
                        : records.substring(at, end);
        Class<?> object = new Class<Object>(name, simple, canonical, head & 255 | place << 8, superclass, interfaces,
                component, tests == null ? null : tests[place >> 8][place & 255], enumConstants);
        made[place] = object;
        return object;
    }

    // the number of WIDTH digits of a base of 64 from '0' at AT
    @Cold
    private static int number(String text, int at, int width) {
        int value = 0;
        for (int digit = 0; digit < width; digit++) {
            value = value * 64 + text.charAt(at + digit) - '0';
        }
        return value;
    }

    public String getName() {
        return name;
    }

    public String getSimpleName() {
        return simpleName;
    }

    public String getCanonicalName() {
        if (component != null) {
            String element = component.getCanonicalName();
            return element == null ? null : element + "[]";
        }
        return canonical == null ? name : canonical.isEmpty() ? null : canonical;
    }

    public String getTypeName() {
        return component != null ? component.getTypeName() + "[]" : name;
    }

    @Cold
    public String getPackageName() {
        Class<?> element = this;
        while (element.component != null) {
            element = element.component;
        }
        int dot = element.name.lastIndexOf('.');
        return (element.kind & 4) != 0 ? "java.lang" : dot < 0 ? "" : element.name.substring(0, dot);
    }

    public boolean isInterface() {
        return (kind & 1) != 0;
    }

    public boolean isArray() {
        return (kind & 2) != 0;
    }

    public boolean isPrimitive() {
        return (kind & 4) != 0;
    }

    public boolean isEnum() {
        return (kind & 8) != 0;
    }

    public boolean isRecord() {
        return (kind & 16) != 0;
    }

    public boolean isAnnotation() {
        return (kind & 32) != 0;
    }

    // a local class has a simple name, an anonymous one none
    public boolean isAnonymousClass() {
        return canonical != null && canonical.isEmpty() && simpleName.isEmpty();
    }

    // a class declared in a block, whose binary name has digits before its simple name,
    // where a member class's has a dollar sign (JLS 13.1)
    public boolean isLocalClass() {
        return canonical != null && canonical.isEmpty() && !simpleName.isEmpty() && (kind & 2) == 0 && !isSynthetic()
                && name.charAt(name.length() - simpleName.length() - 1) != '$';
    }

    // the class of a lambda's values is the one synthetic class a program holds: the
    // lowering sets a bit above every place in its kind, and a Java source declares none
    @Cold
    public boolean isSynthetic() {
        return (kind & (1 << 29)) != 0;
    }

    // whether the class's declaration is sealed, a class's or an interface's: the lowering
    // knows of the sealed types the program and its libraries write; none else
    public native boolean isSealed();

    @SuppressWarnings("unchecked")
    public Class<? super T> getSuperclass() {
        return (Class<? super T>) superclass;
    }

    public Class<?> getComponentType() {
        return component;
    }

    public Class<?> componentType() {
        return component;
    }

    // the class object of the array type of this one, the same each time: one made before
    // the program runs, else the first made where it runs. void has none, nor an array
    // type of 255 dimensions
    @Cold
    public Class<?> arrayType() {
        if ((kind & 4) != 0 && name.equals("void") || name.startsWith("[") && name.lastIndexOf('[') >= 254) {
            throw new UnsupportedOperationException(new IllegalArgumentException());
        }
        return arrayType0(this);
    }

    public boolean isInstance(Object value) {
        return test0(test, value, this);
    }

    @SuppressWarnings("unchecked")
    public T cast(Object value) {
        if (value != null && !test0(test, value, this)) {
            throw new ClassCastException("Cannot cast " + value.getClass().getName() + " to " + name);
        }
        return (T) value;
    }

    public boolean isAssignableFrom(Class<?> other) {
        if (other == this) {
            return true;
        }
        if ((kind & 2) != 0) {
            // an array of references is one of what its elements are
            return (other.kind & 2) != 0 && (component.kind & 4) == 0
                    && (other.component.kind & 4) == 0 && component.isAssignableFrom(other.component);
        }
        if ((other.kind & 4) != 0) {
            return false;
        }
        if (superclass == null && (kind & 5) == 0) {
            // Object: every class, interface and array type
            return true;
        }
        if (other.superclass != null && isAssignableFrom(other.superclass)) {
            return true;
        }
        for (Class<?> implemented : other.interfaces) {
            if (isAssignableFrom(implemented)) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    public T[] getEnumConstants() {
        return constants == null ? null : (T[]) constants0(constants);
    }

    // the methods the class's source declares, the ones the language declares with them
    // (an enum's values and valueOf, a record's accessors and Object's three) after
    // them; of a class of the JDK, its public and protected ones; none of an array or a
    // primitive type. Each in full where the program asks more of a method than its name
    // and its class, else by name. A class whose members the program does not keep lists
    // none of its own, here and in every list below, as a native image lists none of a
    // type no reachability metadata registers: its public methods are those of the
    // classes above it, its public fields those of the classes and the interfaces above
    @Cold
    public Method[] getDeclaredMethods() {
        Object[] full = (kind & 6) != 0 ? null : members0(this, 0);
        if (full != null) {
            return methods(full, full.length);
        }
        String names = methods0(this);
        if (names == null) {
            unregistered(this, name, 0, 0, null);
            return new Method[0];
        }
        int count = names.isEmpty() ? 0 : 1;
        for (int at = 0; at < names.length(); at++) {
            if (names.charAt(at) == ' ') {
                count++;
            }
        }
        Method[] declared = new Method[count];
        int start = 0;
        for (int index = 0; index < count; index++) {
            int end = names.indexOf(' ', start);
            end = end < 0 ? names.length() : end;
            declared[index] = method0(this, names.substring(start, end), index);
            start = end + 1;
        }
        return declared;
    }

    // the interfaces the class or interface declares, in their order; an array type's
    // two. A class of the JDK has those of this library's class that the program has
    @Cold
    public Class<?>[] getInterfaces() {
        Class<?>[] declared = new Class<?>[interfaces.length];
        for (int index = 0; index < declared.length; index++) {
            declared[index] = interfaces[index];
        }
        return declared;
    }

    // the method the class declares by that name and those types, whatever its access (of
    // a class of the JDK, a public or a protected one); a class whose members the program
    // does not keep has none, but one the lowering can tell it declares, which is refused
    // where the program runs. A call naming no type finds a method of no parameter by its
    // name alone
    @Cold
    public Method getDeclaredMethod(String name, Class<?>... parameterTypes) throws NoSuchMethodException {
        if (name == null) {
            throw new NullPointerException();
        }
        unregistered(this, this.name, 1, 0, name);
        if (parameterTypes != null && parameterTypes.length != 0) {
            // by its types, where a call of the program names some
            return methodsTyped0() ? declaredTyped(name, parameterTypes) : null;
        }
        Method found = (kind & 6) != 0 ? null : declaredMethod0(this, name);
        if (found == null) {
            throw new NoSuchMethodException(this.name + "." + name + "()");
        }
        return found;
    }

    @Cold
    private Method declaredTyped(String name, Class<?>[] parameterTypes) throws NoSuchMethodException {
        Object[] declared = (kind & 6) != 0 ? null : members0(this, 0);
        for (Object each : declared == null ? new Object[0] : declared) {
            Method method = (Method) each;
            if (method.getName().equals(name) && takes(method.getParameterTypes(), parameterTypes)) {
                return method;
            }
        }
        throw new NoSuchMethodException(signature(this.name, name, parameterTypes));
    }

    // the public method the class has by that name and those types: its own or a class
    // above it's, else one an interface it implements declares that is not static. A call
    // naming no type finds a method of no parameter by its name alone, through the classes
    // above and then the interfaces
    @Cold
    public Method getMethod(String name, Class<?>... parameterTypes) throws NoSuchMethodException {
        if (name == null) {
            throw new NullPointerException();
        }
        unregistered(this, this.name, 2, 0, name);
        if (parameterTypes != null && parameterTypes.length != 0) {
            // by its types, where a call of the program names some
            return methodsTyped0() ? publicTyped(name, parameterTypes) : null;
        }
        Method found = (kind & 4) != 0 ? null : publicMethod(name);
        if (found == null) {
            throw new NoSuchMethodException(this.name + "." + name + "()");
        }
        return found;
    }

    @Cold
    private Method publicTyped(String name, Class<?>[] parameterTypes) throws NoSuchMethodException {
        Object[] listed = publicListed();
        for (int index = 0; index < listed.length - 1; index++) {
            Method method = (Method) listed[index];
            if (method.getName().equals(name) && takes(method.getParameterTypes(), parameterTypes)) {
                return copied0(method);
            }
        }
        if (listed[listed.length - 1] != null) {
            throw new UnsupportedOperationException("getMethod(\"" + name + "\") of " + this.name + ", under "
                    + listed[listed.length - 1] + ", is not supported by the experimental Java subset yet");
        }
        throw new NoSuchMethodException(signature(this.name, name, parameterTypes));
    }

    // the public methods of the class and of the classes and interfaces above it, as a JDK
    // lists them: of a signature the one a class declares before an interface's, the one
    // below before the one above, so that a method overridden is left out; none of a
    // primitive type, Object's of an array type. One whose class the library does not have
    // (a class of the JDK above, which only the JDK's classes reach) is refused where the
    // program runs
    @Cold
    public Method[] getMethods() {
        unregistered(this, name, 3, 0, null);
        Object[] listed = publicListed();
        if (listed[listed.length - 1] != null) {
            throw new UnsupportedOperationException("getMethods() of " + name + ", under " + listed[listed.length - 1]
                    + ", is not supported by the experimental Java subset yet");
        }
        Method[] copies = new Method[listed.length - 1];
        for (int index = 0; index < copies.length; index++) {
            copies[index] = copied0((Method) listed[index]);
        }
        return copies;
    }

    // the public methods and, last, the name of a class above that the library does not
    // have, else null. A class whose members the program does not keep adds none of its
    // own, as a native image lists a type no reachability metadata registers: it has those
    // of the class above it, read off the object -- the walk is the library's, no question
    // of the program's that has the classes above answer their members
    @Cold
    private Object[] publicListed() {
        Object[] listed = publicMethods;
        if (listed == null) {
            listed = members0(this, 3);
            if (listed == null) {
                listed = superclass == null ? new Object[1] : superclass.publicListed();
            }
            publicMethods = listed;
        }
        return listed;
    }

    // the methods a class declares, in full (members0's kind 0), made once: what a
    // library's class's lookup by a name (the lowering's Method.named) and the public lists
    // gathered over the classes above read
    @Cold
    static Object[] declaredListed(Class<?> type) {
        Object[] listed = type.declaredMethods;
        if (listed == null) {
            listed = members0(type, 0);
            type.declaredMethods = listed;
        }
        return listed;
    }

    // whether a member takes the types looked for
    @Cold
    private static boolean takes(Class<?>[] own, Class<?>[] types) {
        int given = types == null ? 0 : types.length;
        if (own.length != given) {
            return false;
        }
        for (int index = 0; index < given; index++) {
            if (own[index] != types[index]) {
                return false;
            }
        }
        return true;
    }

    // the name of a member with the types it was looked for by, as NoSuchMethodException
    // tells it
    @Cold
    private static String signature(String type, String name, Class<?>[] types) {
        StringBuilder written = new StringBuilder(type).append('.').append(name).append('(');
        if (types != null) {
            for (int index = 0; index < types.length; index++) {
                if (index > 0) {
                    written.append(',');
                }
                written.append(types[index] == null ? "null" : types[index].getName());
            }
        }
        return written.append(')').toString();
    }

    @Cold
    private static Method[] methods(Object[] members, int count) {
        Method[] taken = new Method[count];
        for (int index = 0; index < count; index++) {
            taken[index] = (Method) members[index];
        }
        return taken;
    }

    @Cold
    private Method publicMethod(String name) {
        for (Class<?> type = this; type != null; type = type.getSuperclass()) {
            // an array type declares none
            Method own = (type.kind & 2) != 0 ? null : declaredMethod0(type, name);
            if (own != null && (own.getModifiers() & 1) != 0) {
                return own;
            }
        }
        for (Class<?> type = this; type != null && type != Object.class; type = type.getSuperclass()) {
            Method inherited = interfaceMethod(type, name);
            if (inherited != null) {
                return inherited;
            }
        }
        return null;
    }

    @Cold
    private static Method interfaceMethod(Class<?> type, String name) {
        for (Class<?> implemented : type.getInterfaces()) {
            Method own = declaredMethod0(implemented, name);
            if (own != null && (own.getModifiers() & 9) == 1) {
                return own;
            }
            Method above = interfaceMethod(implemented, name);
            if (above != null) {
                return above;
            }
        }
        return null;
    }

    // the field the class declares by that name, whatever its access (of a class of the
    // JDK, a public or a protected one); a class whose members the program does not keep
    // has none, but one of a class of the JDK it declares, which is refused where the
    // program runs
    @Cold
    public Field getDeclaredField(String name) throws NoSuchFieldException {
        if (name == null) {
            throw new NullPointerException();
        }
        unregistered(this, this.name, 4, 0, name);
        Field found = (kind & 6) != 0 ? null : declaredField0(this, name);
        if (found == null) {
            throw new NoSuchFieldException(name);
        }
        return found;
    }

    // the public field the class has by that name: its own, else an interface's it
    // implements (each before those it extends), else a class above it's
    @Cold
    public Field getField(String name) throws NoSuchFieldException {
        if (name == null) {
            throw new NullPointerException();
        }
        unregistered(this, this.name, 5, 0, name);
        Field found = (kind & 6) != 0 ? null : publicField(name);
        if (found == null) {
            throw new NoSuchFieldException(name);
        }
        return found;
    }

    @Cold
    private Field publicField(String name) {
        Field own = declaredField0(this, name);
        if (own != null && (own.getModifiers() & 1) != 0) {
            return own;
        }
        for (Class<?> implemented : getInterfaces()) {
            Field inherited = implemented.publicField(name);
            if (inherited != null) {
                return inherited;
            }
        }
        Class<?> above = getSuperclass();
        return above == null || above == Object.class ? null : above.publicField(name);
    }

    // the fields the class declares, whatever their access (of a class of the JDK, the
    // public and protected ones); none of an array or a primitive type
    @Cold
    public Field[] getDeclaredFields() {
        unregistered(this, name, 6, 0, null);
        Object[] declared = (kind & 6) != 0 ? null : members0(this, 1);
        Field[] taken = new Field[declared == null ? 0 : declared.length];
        for (int index = 0; index < taken.length; index++) {
            taken[index] = (Field) declared[index];
        }
        return taken;
    }

    // the public fields of the class, of the interfaces above it and of the classes above
    // it
    @Cold
    public Field[] getFields() {
        unregistered(this, name, 7, 0, null);
        return publicFields(new Field[0]);
    }

    @Cold
    private Field[] publicFields(Field[] found) {
        // a class whose members the program does not keep adds none of its own
        Object[] declared = (kind & 6) != 0 ? null : members0(this, 1);
        Field[] more = found;
        for (Object each : declared == null ? new Object[0] : declared) {
            Field field = (Field) each;
            boolean listed = false;
            for (Field taken : more) {
                listed |= taken.equals(field);
            }
            if ((field.getModifiers() & 1) != 0 && !listed) {
                Field[] grown = new Field[more.length + 1];
                for (int index = 0; index < more.length; index++) {
                    grown[index] = more[index];
                }
                grown[more.length] = field;
                more = grown;
            }
        }
        for (Class<?> implemented : getInterfaces()) {
            more = implemented.publicFields(more);
        }
        Class<?> above = getSuperclass();
        return above == null ? more : above.publicFields(more);
    }

    // the class of a binary name: one the lowering listed in an index of annotated
    // classes the program asks for, the only classes a name computed where the program
    // runs can find
    @Cold
    public static Class<?> forName(String name) throws ClassNotFoundException {
        return forName(name, true, null);
    }

    @Cold
    public static Class<?> forName(String name, boolean initialize, ClassLoader loader)
            throws ClassNotFoundException {
        if (name == null) {
            throw new NullPointerException();
        }
        Class<?> found = named0(name);
        if (found == null) {
            unregisteredName(name, 0);
            throw new ClassNotFoundException(name);
        }
        if (initialize) {
            initialize0(found);
        }
        return found;
    }

    @SuppressWarnings("unchecked")
    public <U> Class<? extends U> asSubclass(Class<U> type) {
        if (!type.isAssignableFrom(this)) {
            throw new ClassCastException(toString() + " cannot be cast to " + type.toString());
        }
        return (Class<? extends U>) this;
    }

    // the annotation of a type the class carries where the program can read it (its
    // retention is RUNTIME): written on the class, or on a class above it where the
    // annotation type is @Inherited. A new object each time, as its arrays are
    @SuppressWarnings("unchecked")
    public <A extends Annotation> A getAnnotation(Class<A> annotationClass) {
        if (annotationClass == null) {
            throw new NullPointerException();
        }
        return (A) annotation0(this, annotationClass, false);
    }

    @SuppressWarnings("unchecked")
    public <A extends Annotation> A getDeclaredAnnotation(Class<A> annotationClass) {
        if (annotationClass == null) {
            throw new NullPointerException();
        }
        return (A) annotation0(this, annotationClass, true);
    }

    public boolean isAnnotationPresent(Class<? extends Annotation> annotationClass) {
        return getAnnotation(annotationClass) != null;
    }

    // the annotations of the class: those of an inherited type a class above carries, then
    // its own, an own one of a type taking the inherited one's place, as a JDK lists them
    public Annotation[] getAnnotations() {
        return annotations(1);
    }

    public Annotation[] getDeclaredAnnotations() {
        return annotations(0);
    }

    private Annotation[] annotations(int what) {
        return rontolisp.internal.Annotations.listed((kind & 6) != 0 ? null : annotations0(this, null, what));
    }

    // of a type the class carries none of, directly or in a container, those a class above
    // carries where the type is inherited
    public <A extends Annotation> A[] getAnnotationsByType(Class<A> annotationClass) {
        A[] own = getDeclaredAnnotationsByType(annotationClass);
        Class<?> above = getSuperclass();
        if (own.length > 0 || above == null
                || !annotationClass.isAnnotationPresent(java.lang.annotation.Inherited.class)) {
            return own;
        }
        return above.getAnnotationsByType(annotationClass);
    }

    // the type parameters the class declares, in their order; none of an array or a
    // primitive type
    @Cold
    @SuppressWarnings("unchecked")
    public TypeVariable<Class<T>>[] getTypeParameters() {
        unregistered(this, name, 8, 1, null);
        Object[] made = (kind & 6) != 0 ? null : (Object[]) generic0(this, null, 0, this);
        TypeVariable<Class<T>>[] taken = new TypeVariable[made == null ? 0 : made.length];
        for (int index = 0; index < taken.length; index++) {
            taken[index] = (TypeVariable<Class<T>>) made[index];
        }
        return taken;
    }

    // the class it extends as its declaration writes it: a parameterized type where it gives
    // type arguments, else the class; none of an interface, a primitive type or Object
    @Cold
    public Type getGenericSuperclass() {
        if ((kind & 5) != 0) {
            return null;
        }
        unregistered(this, name, 9, 1, null);
        Object made = (kind & 2) != 0 ? null : generic0(this, null, 1, this);
        return made != null ? (Type) made : getSuperclass();
    }

    // the interfaces it implements or extends as its declaration writes them
    @Cold
    public Type[] getGenericInterfaces() {
        unregistered(this, name, 10, 1, null);
        Object made = (kind & 6) != 0 ? null : generic0(this, null, 2, this);
        Object[] all = made != null ? (Object[]) made : getInterfaces();
        Type[] taken = new Type[all.length];
        for (int index = 0; index < taken.length; index++) {
            taken[index] = (Type) all[index];
        }
        return taken;
    }

    // the use of the class it extends, with the type annotations written in it; none of an
    // interface, an array or a primitive type or Object
    @Cold
    public AnnotatedType getAnnotatedSuperclass() {
        Type above = (kind & 2) != 0 ? null : getGenericSuperclass();
        return above == null ? null
                : rontolisp.internal.AnnotatedTypes.of(above, rontolisp.internal.AnnotatedTypes.annotated0(this, null, 1));
    }

    // the uses of the interfaces it implements or extends; none of an array or a primitive
    // type
    @Cold
    public AnnotatedType[] getAnnotatedInterfaces() {
        Type[] implemented = (kind & 6) != 0 ? new Type[0] : getGenericInterfaces();
        return rontolisp.internal.AnnotatedTypes.all(implemented,
                (kind & 6) != 0 ? null : rontolisp.internal.AnnotatedTypes.annotated0(this, null, 2), 0);
    }

    // its modifiers, its kind, its name and its type parameters with their bounds
    @Cold
    public String toGenericString() {
        if ((kind & 6) != 0) {
            return getTypeName();
        }
        StringBuilder written = new StringBuilder();
        int modifiers = getModifiers();
        int shown = modifiers & Modifier.classModifiers();
        if (shown != 0) {
            written.append(Modifier.toString(shown)).append(' ');
        }
        if ((modifiers & 0x2000) != 0) {
            written.append('@');
        }
        written.append((kind & 1) != 0 ? "interface" : (kind & 8) != 0 ? "enum" : (kind & 16) != 0 ? "record" : "class")
            .append(' ')
            .append(name);
        TypeVariable<Class<T>>[] parameters = getTypeParameters();
        for (int index = 0; index < parameters.length; index++) {
            written.append(index == 0 ? "<" : ",").append(parameters[index].getName());
            Type[] bounds = parameters[index].getBounds();
            if (bounds.length != 1 || !bounds[0].getTypeName().equals("java.lang.Object")) {
                for (int at = 0; at < bounds.length; at++) {
                    written.append(at == 0 ? " extends " : " & ").append(bounds[at].getTypeName());
                }
            }
        }
        return parameters.length > 0 ? written.append('>').toString() : written.toString();
    }

    // the class the class's declaration stands in -- of a local or an anonymous class the
    // class whose code declares it --; none of a top-level class, an array or a primitive
    // type
    @Cold
    public Class<?> getEnclosingClass() {
        return (kind & 6) != 0 ? null : (Class<?>) enclosing0(this);
    }

    // the class a member class is a member of; none of a local or an anonymous class
    public Class<?> getDeclaringClass() {
        return canonical != null && canonical.isEmpty() ? null : getEnclosingClass();
    }

    public boolean isMemberClass() {
        return getDeclaringClass() != null;
    }

    // the method whose code declares a local or an anonymous class, which the subset does
    // not know; none of any other class
    @Cold
    public Method getEnclosingMethod() {
        if (canonical != null && canonical.isEmpty() && !isSynthetic()) {
            throw new UnsupportedOperationException("getEnclosingMethod() of " + name
                    + ", a local or an anonymous class, is not supported by the experimental Java subset yet");
        }
        return null;
    }

    private static native Object enclosing0(Class<?> type);

    // the member classes the class declares -- not its local or anonymous ones --, a new
    // array each time; none of an array or a primitive type
    @Cold
    public Class<?>[] getDeclaredClasses() {
        unregistered(this, name, 11, 0, null);
        if ((kind & 6) != 0) {
            return new Class<?>[0];
        }
        Object[] made = (Object[]) declaredClasses0(this);
        Class<?>[] taken = new Class<?>[made.length];
        for (int index = 0; index < taken.length; index++) {
            taken[index] = (Class<?>) made[index];
        }
        return taken;
    }

    private static native Object declaredClasses0(Class<?> type);

    // the components of a record, in their order, new ones each time; null of any other
    // class
    @Cold
    public RecordComponent[] getRecordComponents() {
        Object[] made = (kind & 16) == 0 ? null : (Object[]) components0(this);
        if (made == null) {
            return null;
        }
        RecordComponent[] taken = new RecordComponent[made.length];
        for (int index = 0; index < taken.length; index++) {
            taken[index] = (RecordComponent) made[index];
        }
        return taken;
    }

    // the package of the class -- of an array's element class --, none of a primitive type
    // or an array of one: one object for each package's name
    @Cold
    public Package getPackage() {
        Class<?> element = this;
        while (element.component != null) {
            element = element.component;
        }
        return (element.kind & 4) != 0 ? null : Package.of(getPackageName());
    }

    // the constructor the class declares taking those types: one of no parameter of a class
    // of the program or of a library it uses, any of a class of the program or a public or
    // protected one of a class of the JDK
    @Cold
    @SuppressWarnings("unchecked")
    public Constructor<T> getDeclaredConstructor(Class<?>... parameterTypes) throws NoSuchMethodException {
        if (parameterTypes != null && parameterTypes.length != 0) {
            // by its types, where a call of the program names some
            unregistered(this, name, 12, 0, null);
            return constructorsTyped0() ? (Constructor<T>) constructorTyped(parameterTypes, false) : null;
        }
        Object found = (kind & 7) != 0 ? null : constructor0(this);
        if (found == null) {
            unregistered(this, name, 12, 0, null);
            throw new NoSuchMethodException(name + ".<init>()");
        }
        return (Constructor<T>) found;
    }

    // the public constructor the class declares taking those types
    @Cold
    @SuppressWarnings("unchecked")
    public Constructor<T> getConstructor(Class<?>... parameterTypes) throws NoSuchMethodException {
        if (parameterTypes != null && parameterTypes.length != 0) {
            unregistered(this, name, 13, 0, null);
            return constructorsTyped0() ? (Constructor<T>) constructorTyped(parameterTypes, true) : null;
        }
        Object found = (kind & 7) != 0 ? null : constructor0(this);
        if (found == null || (((Constructor<T>) found).getModifiers() & 1) == 0) {
            unregistered(this, name, 13, 0, null);
            throw new NoSuchMethodException(name + ".<init>()");
        }
        return (Constructor<T>) found;
    }

    @Cold
    private Object constructorTyped(Class<?>[] parameterTypes, boolean publicOnly) throws NoSuchMethodException {
        Object[] declared = (kind & 7) != 0 ? null : members0(this, 2);
        for (Object each : declared == null ? new Object[0] : declared) {
            Constructor<?> constructor = (Constructor<?>) each;
            if (takes(constructor.getParameterTypes(), parameterTypes)
                    && (!publicOnly || (constructor.getModifiers() & 1) != 0)) {
                return each;
            }
        }
        throw new NoSuchMethodException(signature(name, "<init>", parameterTypes));
    }

    // the constructors the class declares: of a class of the program's; none of an
    // interface, an array or a primitive type
    @Cold
    public Constructor<?>[] getDeclaredConstructors() {
        unregistered(this, name, 14, 0, null);
        Object[] declared = (kind & 7) != 0 ? null : members0(this, 2);
        Constructor<?>[] taken = new Constructor<?>[declared == null ? 0 : declared.length];
        for (int index = 0; index < taken.length; index++) {
            taken[index] = (Constructor<?>) declared[index];
        }
        return taken;
    }

    // the public ones of them
    @Cold
    public Constructor<?>[] getConstructors() {
        java.util.ArrayList<Constructor<?>> found = new java.util.ArrayList<>();
        for (Constructor<?> each : getDeclaredConstructors()) {
            if ((each.getModifiers() & 1) != 0) {
                found.add(each);
            }
        }
        return found.toArray(new Constructor<?>[0]);
    }

    // the modifiers a class's declaration writes and the language gives it, as Modifier
    // decodes them (and an enum's bit, 0x4000): a class of the program, of a library it uses
    // and the library's own that is no public class of the JDK; a class of the JDK's, an
    // array type's and a primitive type's as a JDK answers them
    public native int getModifiers();

    // an instance made by the constructor of no parameter, as the class calling may make one:
    // what the constructor throws is thrown as it is
    @Deprecated(since = "9")
    public native T newInstance() throws InstantiationException, IllegalAccessException;

    // the modifiers of a class none of those is: no declaration the lowering reads, no row
    // of the JDK's table
    @Cold
    static int unknownModifiers(Class<?> type) {
        throw new UnsupportedOperationException("getModifiers() of " + type.name
                + ", no class of the program or of the JDK, is not supported by the experimental Java subset yet");
    }

    // a resource beside the class, as its loader finds it: a name with no leading '/' in
    // the class's package. The lowering finds it, so the name is a constant; a class of
    // the JDK and a primitive type have none of the program's
    public native InputStream getResourceAsStream(String name);

    // where that resource was found when the program was compiled
    public native java.net.URL getResource(String name);

    // the program's loader for a class of the program, the system's for one of a library
    // on the source path, none for a class of the JDK and a primitive type
    public native ClassLoader getClassLoader();

    // the unnamed module of that loader, java.base for none
    public native Module getModule();

    // one domain for every class, with no code source: a JDK's answer for a class of its
    // own, where a class of the program has the directory or the archive it was loaded
    // from, which no target has
    @Cold
    public java.security.ProtectionDomain getProtectionDomain() {
        return ClassLoader.domain();
    }

    // the binary name of the class a resource is found beside -- an array's element
    // class --, or null for a primitive type
    @Cold
    static String located(Class<?> type) {
        Class<?> element = type;
        while (element.component != null) {
            element = element.component;
        }
        return (element.kind & 4) != 0 ? null : element.name;
    }

    // how far the loader of the class a resource is found beside reaches, which the
    // lowering keeps in the kind's bits 6 and 7 where a call tells many classes apart by
    // it: 2 the program's (its source tree, then the source path), 1 the system's (the
    // source path), 0 none (a class of the JDK, a primitive type)
    @Cold
    private static int reach(Class<?> type) {
        Class<?> element = type;
        while (element.component != null) {
            element = element.component;
        }
        return element.kind >> 6 & 3;
    }

    // getClassLoader() told by the reach
    @Cold
    static ClassLoader loaderOf(Class<?> type) {
        int reach = reach(type);
        return reach == 2 ? ClassLoader.program() : reach == 1 ? ClassLoader.getSystemClassLoader() : null;
    }

    // getResourceAsStream and getResource of a name computed where the program runs, told
    // by the reach: the name looked up beside the class's package
    @Cold
    static InputStream beside(Class<?> type, String name) {
        int reach = reach(type);
        return reach == 0 ? null : rontolisp.internal.ResourceTable.beside(reach, directory(type), name);
    }

    @Cold
    static java.net.URL besideUrl(Class<?> type, String name) {
        int reach = reach(type);
        return reach == 0 ? null : rontolisp.internal.ResourceTable.besideUrl(reach, directory(type), name);
    }

    // the directory of the package of the class a resource is found beside, "" for none
    @Cold
    private static String directory(Class<?> type) {
        String found = located(type);
        return found.substring(0, found.lastIndexOf('.') + 1).replace('.', '/');
    }

    @Cold
    public String toString() {
        return ((kind & 1) != 0 ? "interface " : (kind & 4) != 0 ? "" : "class ") + name;
    }

    // whether VALUE is an instance of TYPE by its function TEST; where the lowering leaves
    // an array type's class object, or one whose instances are structures alone, none (TEST
    // null), whether the class of VALUE is TYPE or under it
    private static native boolean test0(Object test, Object value, Class<?> type);

    private static boolean structureUnder(Class<?> type, Object value) {
        Class<?> of = structureClass0(value);
        return of != null && type.isAssignableFrom(of);
    }

    // the class object of the class of a structure, found by its tag, or of an array; null
    // for any other value
    private static native Class<?> structureClass0(Object value);

    private static native Object[] constants0(Object constants);

    // the constants of an enum a set or a map of them is made over (Support.universe):
    // held by the class objects of the enums such a call names, where getEnumConstants
    // has every enum's class object hold its own
    private static Object[] universe(Class<?> type) {
        return type.constants == null ? null : constants0(type.constants);
    }

    // the names of the methods the class declares, a space between two; null for a class
    // whose methods are not known
    // reports a reflection question (an id, and the member's name where it is looked up
    // by one; 0 its members, 1 its generic signature) of a class whose members the
    // program does not keep, where the program asked for the report
    // (--java-reflection-report), once per class and question; the
    // lowering drops the call where the program did not ask, and the question answers as
    // an unregistered type
    private static native void unregistered(Class<?> type, String name, int question, int what, String asked);

    // reports a class no reachability metadata declares that Class.forName finds no class
    // for: its name and a question id, once each; as unregistered does
    private static native void unregisteredName(String name, int question);

    private static native String methods0(Class<?> type);

    // a new object standing for the method of the class at that place among them
    private static native Method method0(Class<?> type, String name, int index);

    // the class object of a binary name among the classes an index lists, or null
    private static native Class<?> named0(String name);

    // runs the static initialization of a class found by its name, if it has not run
    private static native void initialize0(Class<?> type);

    // a new annotation of a type the class carries, or null
    private static native Object annotation0(Class<?> type, Class<?> annotationType, boolean declared);

    // the Constructor of no parameter of a class, or null where it declares none
    private static native Object constructor0(Class<?> type);

    // a new Method of the method of no parameter a class declares by a name, or null
    // where it declares none; refused for a class whose members are not kept
    private static native Method declaredMethod0(Class<?> type, String name);

    // a new Field of the field a class declares by a name, or null where it declares
    // none; refused for a class whose members are not kept
    private static native Field declaredField0(Class<?> type, String name);

    // new objects of the members a class declares: its methods (0), its fields (1), its
    // constructors (2), or the public methods it has (3: with a last element naming a class
    // above it the library does not have, else null); null for a class whose members are
    // not kept
    private static native Object[] members0(Class<?> type, int kind);

    // a new object of a method this keeps, not accessible (Method.copied)
    private static native Method copied0(Method method);

    // whether a call of the program looks a method up by its types, and a constructor: the
    // lookups by types of each are lowered where one does
    private static native boolean methodsTyped0();

    private static native boolean constructorsTyped0();

    // the class object of a class's array type
    private static native Class<?> arrayType0(Class<?> type);

    // what the lowering answers of the generic signature of the class (member null), of a
    // method, a constructor or a field it declares (java.lang.reflect.Types)
    private static native Object generic0(Class<?> type, Object member, int what, Object declaration);

    // new annotations of the class (member null) or of a member: 0 its own, 1 a class's
    // with the inherited ones (java.lang.reflect.AccessibleObject)
    private static native Object annotations0(Class<?> type, Object member, int what);

    // new components of a record
    private static native Object components0(Class<?> type);
}
