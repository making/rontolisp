// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.beans;

import java.lang.reflect.Method;
import rontolisp.internal.Cold;

// getParameterDescriptors answers a copy of the array each call; toString writes the
// descriptors as a JDK 25 does (probed), "={" before the first and ", " between them, so an
// empty array is "parameterDescriptors}".
@Cold
public class MethodDescriptor extends FeatureDescriptor {

    private final Method method;

    private final ParameterDescriptor[] parameterDescriptors;

    public MethodDescriptor(Method method) {
        this(method, null);
    }

    public MethodDescriptor(Method method, ParameterDescriptor[] parameterDescriptors) {
        setName(method.getName());
        this.method = method;
        this.parameterDescriptors = parameterDescriptors != null ? parameterDescriptors.clone() : null;
    }

    public synchronized Method getMethod() {
        return method;
    }

    public ParameterDescriptor[] getParameterDescriptors() {
        return parameterDescriptors != null ? parameterDescriptors.clone() : null;
    }

    void descriptorText(StringBuilder text) {
        append(text, "method", method);
        if (parameterDescriptors != null) {
            text.append("; parameterDescriptors");
            for (int i = 0; i < parameterDescriptors.length; i++) {
                text.append(i == 0 ? "={" : ", ").append(parameterDescriptors[i]);
            }
            text.append('}');
        }
    }
}
