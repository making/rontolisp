// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.beans;

import rontolisp.internal.Cold;

// The name is the class's binary name past its package (a JDK 25's, probed: Outer$Inner).
@Cold
public class BeanDescriptor extends FeatureDescriptor {

    private final Class<?> beanClass;

    private final Class<?> customizerClass;

    public BeanDescriptor(Class<?> beanClass) {
        this(beanClass, null);
    }

    public BeanDescriptor(Class<?> beanClass, Class<?> customizerClass) {
        String binary = beanClass.getName();
        this.beanClass = beanClass;
        this.customizerClass = customizerClass;
        setName(binary.substring(binary.lastIndexOf('.') + 1));
    }

    public Class<?> getBeanClass() {
        return beanClass;
    }

    public Class<?> getCustomizerClass() {
        return customizerClass;
    }

    void descriptorText(StringBuilder text) {
        append(text, "beanClass", beanClass);
        append(text, "customizerClass", customizerClass);
    }
}
