// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.beans;

import java.util.Enumeration;
import java.util.Hashtable;
import java.util.Map;
import rontolisp.internal.Cold;

// The named values are a Hashtable's, whose order attributeNames and toString answer in
// (that of a JDK 25, probed) and whose null key or value throws. toString writes the
// display name and the short description only where set, then what a subclass adds
// (descriptorText), in the order and words a JDK 25 writes them.
@Cold
public class FeatureDescriptor {

    private String name;

    private String displayName;

    private String shortDescription;

    private boolean expert;

    private boolean hidden;

    private boolean preferred;

    private Hashtable<String, Object> values;

    public FeatureDescriptor() {
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDisplayName() {
        return displayName != null ? displayName : getName();
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public boolean isExpert() {
        return expert;
    }

    public void setExpert(boolean expert) {
        this.expert = expert;
    }

    public boolean isHidden() {
        return hidden;
    }

    public void setHidden(boolean hidden) {
        this.hidden = hidden;
    }

    public boolean isPreferred() {
        return preferred;
    }

    public void setPreferred(boolean preferred) {
        this.preferred = preferred;
    }

    public String getShortDescription() {
        return shortDescription != null ? shortDescription : getDisplayName();
    }

    public void setShortDescription(String text) {
        this.shortDescription = text;
    }

    public void setValue(String attributeName, Object value) {
        if (values == null) {
            values = new Hashtable<>();
        }
        values.put(attributeName, value);
    }

    public Object getValue(String attributeName) {
        if (values == null) {
            if (attributeName == null) {
                throw new NullPointerException();
            }
            return null;
        }
        return values.get(attributeName);
    }

    public Enumeration<String> attributeNames() {
        if (values == null) {
            values = new Hashtable<>();
        }
        return values.keys();
    }

    public String toString() {
        StringBuilder text = new StringBuilder(getClass().getName());
        text.append("[name=").append(name);
        if (displayName != null) {
            text.append("; displayName=").append(displayName);
        }
        if (shortDescription != null) {
            text.append("; shortDescription=").append(shortDescription);
        }
        if (preferred) {
            text.append("; preferred");
        }
        if (hidden) {
            text.append("; hidden");
        }
        if (expert) {
            text.append("; expert");
        }
        if (values != null && !values.isEmpty()) {
            text.append("; values={");
            boolean first = true;
            for (Map.Entry<String, Object> entry : values.entrySet()) {
                if (!first) {
                    text.append("; ");
                }
                first = false;
                text.append(entry.getKey()).append('=').append(entry.getValue());
            }
            text.append('}');
        }
        descriptorText(text);
        return text.append(']').toString();
    }

    void descriptorText(StringBuilder text) {
    }

    static void append(StringBuilder text, String label, Object value) {
        if (value != null) {
            text.append("; ").append(label).append('=').append(value);
        }
    }

    static String capitalize(String name) {
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }
}
