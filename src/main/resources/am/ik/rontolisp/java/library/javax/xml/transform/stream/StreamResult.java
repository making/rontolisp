// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package javax.xml.transform.stream;

import java.io.File;
import java.io.OutputStream;
import java.io.Writer;

import javax.xml.transform.Result;

// Where the text a transformation makes goes: a stream of bytes or a writer.
public class StreamResult implements Result {

    private OutputStream outputStream;

    private Writer writer;

    private String systemId;

    public StreamResult() {
    }

    public StreamResult(OutputStream outputStream) {
        this.outputStream = outputStream;
    }

    public StreamResult(Writer writer) {
        this.writer = writer;
    }

    public StreamResult(String systemId) {
        this.systemId = systemId;
    }

    public StreamResult(File f) {
        setSystemId(f);
    }

    public void setOutputStream(OutputStream outputStream) {
        this.outputStream = outputStream;
    }

    public OutputStream getOutputStream() {
        return this.outputStream;
    }

    public void setWriter(Writer writer) {
        this.writer = writer;
    }

    public Writer getWriter() {
        return this.writer;
    }

    @Override
    public void setSystemId(String systemId) {
        this.systemId = systemId;
    }

    public void setSystemId(File f) {
        this.systemId = f.toURI().toASCIIString();
    }

    @Override
    public String getSystemId() {
        return this.systemId;
    }

}
