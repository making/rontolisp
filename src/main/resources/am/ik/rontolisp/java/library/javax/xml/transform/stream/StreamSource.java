// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package javax.xml.transform.stream;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;

import javax.xml.transform.Source;

// XML text to read: a stream of its bytes or a reader of its characters. isEmpty as
// org.xml.sax.InputSource's: a stream is asked whether it holds data only where it can be
// marked and reset.
public class StreamSource implements Source {

    private InputStream inputStream;

    private Reader reader;

    private String publicId;

    private String systemId;

    public StreamSource() {
    }

    public StreamSource(InputStream inputStream) {
        this.inputStream = inputStream;
    }

    public StreamSource(InputStream inputStream, String systemId) {
        this.inputStream = inputStream;
        this.systemId = systemId;
    }

    public StreamSource(Reader reader) {
        this.reader = reader;
    }

    public StreamSource(Reader reader, String systemId) {
        this.reader = reader;
        this.systemId = systemId;
    }

    public StreamSource(String systemId) {
        this.systemId = systemId;
    }

    public StreamSource(File f) {
        setSystemId(f);
    }

    public void setInputStream(InputStream inputStream) {
        this.inputStream = inputStream;
    }

    public InputStream getInputStream() {
        return this.inputStream;
    }

    public void setReader(Reader reader) {
        this.reader = reader;
    }

    public Reader getReader() {
        return this.reader;
    }

    public void setPublicId(String publicId) {
        this.publicId = publicId;
    }

    public String getPublicId() {
        return this.publicId;
    }

    @Override
    public void setSystemId(String systemId) {
        this.systemId = systemId;
    }

    @Override
    public String getSystemId() {
        return this.systemId;
    }

    public void setSystemId(File f) {
        this.systemId = f.toURI().toASCIIString();
    }

    @Override
    public boolean isEmpty() {
        return this.publicId == null && this.systemId == null && holdsNone(this.inputStream) && holdsNone(this.reader);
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
