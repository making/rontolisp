// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.security;

import java.io.Serializable;
import java.net.URL;

// Where a class was loaded from. The type alone, to read a domain's code source as:
// nothing makes one -- its constructors take certificates, which the library does not
// have --, so every domain's is null.
public class CodeSource implements Serializable {

    private CodeSource() {
    }

    public final URL getLocation() {
        return null;
    }

}
