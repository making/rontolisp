// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.beans;

import java.util.EventObject;
import rontolisp.internal.Cold;

@Cold
public class PropertyChangeEvent extends EventObject {

    private final String propertyName;

    private final Object oldValue;

    private final Object newValue;

    private Object propagationId;

    public PropertyChangeEvent(Object source, String propertyName, Object oldValue, Object newValue) {
        super(source);
        this.propertyName = propertyName;
        this.oldValue = oldValue;
        this.newValue = newValue;
    }

    public String getPropertyName() {
        return propertyName;
    }

    public Object getOldValue() {
        return oldValue;
    }

    public Object getNewValue() {
        return newValue;
    }

    public Object getPropagationId() {
        return propagationId;
    }

    public void setPropagationId(Object propagationId) {
        this.propagationId = propagationId;
    }

    // the text a JDK 25 writes: the class's binary name, the four values, then the source
    public String toString() {
        return getClass().getName() + "[propertyName=" + propertyName + "; oldValue=" + oldValue + "; newValue="
                + newValue + "; propagationId=" + propagationId + "; source=" + getSource() + "]";
    }
}
