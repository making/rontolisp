// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.zip;

import java.io.IOException;

// Signals a ZIP or GZIP format error.
public class ZipException extends IOException {

    public ZipException() {
        super();
    }

    public ZipException(String s) {
        super(s);
    }
}
