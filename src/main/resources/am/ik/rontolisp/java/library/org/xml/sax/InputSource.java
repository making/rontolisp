// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package org.xml.sax;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;

// isEmpty as the API specification states it; a stream is asked whether it holds data only
// where it can be marked and reset, as a JDK 25's (probed): one that cannot is not empty.
public class InputSource {

    private String publicId;

    private String systemId;

    private InputStream byteStream;

    private String encoding;

    private Reader characterStream;

    public InputSource() {
    }

    public InputSource(String systemId) {
        setSystemId(systemId);
    }

    public InputSource(InputStream byteStream) {
        setByteStream(byteStream);
    }

    public InputSource(Reader characterStream) {
        setCharacterStream(characterStream);
    }

    public void setPublicId(String publicId) {
        this.publicId = publicId;
    }

    public String getPublicId() {
        return publicId;
    }

    public void setSystemId(String systemId) {
        this.systemId = systemId;
    }

    public String getSystemId() {
        return systemId;
    }

    public void setByteStream(InputStream byteStream) {
        this.byteStream = byteStream;
    }

    public InputStream getByteStream() {
        return byteStream;
    }

    public void setEncoding(String encoding) {
        this.encoding = encoding;
    }

    public String getEncoding() {
        return encoding;
    }

    public void setCharacterStream(Reader characterStream) {
        this.characterStream = characterStream;
    }

    public Reader getCharacterStream() {
        return characterStream;
    }

    public boolean isEmpty() {
        return systemId == null && publicId == null && holdsNone(byteStream) && holdsNone(characterStream);
    }

    private static boolean holdsNone(InputStream stream) {
        if (stream == null) {
            return true;
        }
        if (!stream.markSupported()) {
            return false;
        }
        try {
            stream.mark(1);
            int read = stream.read();
            stream.reset();
            return read == -1;
        }
        catch (IOException ex) {
            return false;
        }
    }

    private static boolean holdsNone(Reader reader) {
        if (reader == null) {
            return true;
        }
        if (!reader.markSupported()) {
            return false;
        }
        try {
            reader.mark(1);
            int read = reader.read();
            reader.reset();
            return read == -1;
        }
        catch (IOException ex) {
            return false;
        }
    }
}
