// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.beans;

import java.util.ArrayList;
import java.util.List;
import rontolisp.internal.Cold;

// As a JDK 25 answers (probed): a listener added twice is told twice and removed once a
// call, null among them; each change tells the listeners there were when it began, one event
// for all of them, made only where one listens (so a null source throws only then).
@Cold
public class PropertyEditorSupport implements PropertyEditor {

    private Object value;

    private Object source;

    private List<PropertyChangeListener> listeners;

    public PropertyEditorSupport() {
        this.source = this;
    }

    public PropertyEditorSupport(Object source) {
        if (source == null) {
            throw new NullPointerException();
        }
        this.source = source;
    }

    public Object getSource() {
        return source;
    }

    public void setSource(Object source) {
        this.source = source;
    }

    public void setValue(Object value) {
        this.value = value;
        firePropertyChange();
    }

    public Object getValue() {
        return value;
    }

    public boolean isPaintable() {
        return false;
    }

    public String getJavaInitializationString() {
        return "???";
    }

    public String getAsText() {
        return value != null ? value.toString() : null;
    }

    public void setAsText(String text) throws IllegalArgumentException {
        if (value instanceof String) {
            setValue(text);
            return;
        }
        throw new IllegalArgumentException(text);
    }

    public String[] getTags() {
        return null;
    }

    public boolean supportsCustomEditor() {
        return false;
    }

    public synchronized void addPropertyChangeListener(PropertyChangeListener listener) {
        if (listeners == null) {
            listeners = new ArrayList<>();
        }
        listeners.add(listener);
    }

    public synchronized void removePropertyChangeListener(PropertyChangeListener listener) {
        if (listeners != null) {
            listeners.remove(listener);
        }
    }

    public void firePropertyChange() {
        List<PropertyChangeListener> told;
        synchronized (this) {
            if (listeners == null || listeners.isEmpty()) {
                return;
            }
            told = new ArrayList<>(listeners);
        }
        PropertyChangeEvent event = new PropertyChangeEvent(source, null, null, null);
        for (PropertyChangeListener listener : told) {
            listener.propertyChange(event);
        }
    }
}
