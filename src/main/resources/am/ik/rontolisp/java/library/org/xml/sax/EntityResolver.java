// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package org.xml.sax;

import java.io.IOException;

public interface EntityResolver {

    InputSource resolveEntity(String publicId, String systemId) throws SAXException, IOException;

}
