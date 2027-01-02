// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.beans;

import java.lang.reflect.Method;
import rontolisp.internal.Cold;

// The constructors of the methods themselves. Those finding the methods by their names
// on a class are not here. As a JDK 25 answers (probed): in the default event set, not
// unicast; getListenerMethods the same array each call, getListenerMethodDescriptors a new
// array of the same descriptors.
@Cold
public class EventSetDescriptor extends FeatureDescriptor {

    private final Class<?> listenerType;

    private final Method[] listenerMethods;

    private final MethodDescriptor[] listenerMethodDescriptors;

    private final Method addListenerMethod;

    private final Method removeListenerMethod;

    private final Method getListenerMethod;

    private boolean unicast;

    private boolean inDefaultEventSet = true;

    public EventSetDescriptor(String eventSetName, Class<?> listenerType, Method[] listenerMethods,
            Method addListenerMethod, Method removeListenerMethod) throws IntrospectionException {
        this(eventSetName, listenerType, listenerMethods, addListenerMethod, removeListenerMethod, null);
    }

    public EventSetDescriptor(String eventSetName, Class<?> listenerType, Method[] listenerMethods,
            Method addListenerMethod, Method removeListenerMethod, Method getListenerMethod)
            throws IntrospectionException {
        setName(eventSetName);
        this.listenerType = listenerType;
        this.listenerMethods = listenerMethods;
        this.listenerMethodDescriptors = describe(listenerMethods);
        this.addListenerMethod = addListenerMethod;
        this.removeListenerMethod = removeListenerMethod;
        this.getListenerMethod = getListenerMethod;
    }

    public EventSetDescriptor(String eventSetName, Class<?> listenerType,
            MethodDescriptor[] listenerMethodDescriptors, Method addListenerMethod, Method removeListenerMethod)
            throws IntrospectionException {
        setName(eventSetName);
        this.listenerType = listenerType;
        this.listenerMethodDescriptors = listenerMethodDescriptors != null ? listenerMethodDescriptors.clone()
                : null;
        this.listenerMethods = methods(listenerMethodDescriptors);
        this.addListenerMethod = addListenerMethod;
        this.removeListenerMethod = removeListenerMethod;
        this.getListenerMethod = null;
    }

    private static MethodDescriptor[] describe(Method[] methods) {
        if (methods == null) {
            return null;
        }
        MethodDescriptor[] described = new MethodDescriptor[methods.length];
        for (int i = 0; i < methods.length; i++) {
            described[i] = new MethodDescriptor(methods[i]);
        }
        return described;
    }

    private static Method[] methods(MethodDescriptor[] descriptors) {
        if (descriptors == null) {
            return null;
        }
        Method[] methods = new Method[descriptors.length];
        for (int i = 0; i < descriptors.length; i++) {
            methods[i] = descriptors[i].getMethod();
        }
        return methods;
    }

    public Class<?> getListenerType() {
        return listenerType;
    }

    public synchronized Method[] getListenerMethods() {
        return listenerMethods;
    }

    public synchronized MethodDescriptor[] getListenerMethodDescriptors() {
        return listenerMethodDescriptors != null ? listenerMethodDescriptors.clone() : null;
    }

    public synchronized Method getAddListenerMethod() {
        return addListenerMethod;
    }

    public synchronized Method getRemoveListenerMethod() {
        return removeListenerMethod;
    }

    public synchronized Method getGetListenerMethod() {
        return getListenerMethod;
    }

    public void setUnicast(boolean unicast) {
        this.unicast = unicast;
    }

    public boolean isUnicast() {
        return unicast;
    }

    public void setInDefaultEventSet(boolean inDefaultEventSet) {
        this.inDefaultEventSet = inDefaultEventSet;
    }

    public boolean isInDefaultEventSet() {
        return inDefaultEventSet;
    }

    void descriptorText(StringBuilder text) {
        if (unicast) {
            text.append("; unicast");
        }
        if (inDefaultEventSet) {
            text.append("; inDefaultEventSet");
        }
        append(text, "listenerType", listenerType);
        append(text, "getListenerMethod", getListenerMethod);
        append(text, "addListenerMethod", addListenerMethod);
        append(text, "removeListenerMethod", removeListenerMethod);
    }
}
