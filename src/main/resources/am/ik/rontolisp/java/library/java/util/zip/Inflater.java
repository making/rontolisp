// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour, RFC 1950-1952 and a JDK 25's answers to probes
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// The decompressor is the streaming decoder the front ends share: the primitives of
// rontolisp.internal.Inflate over eval/inflate.lisp on wasm and runtime/RontoInflate on
// the interpreter and the JVM (.kb/fetch-http.md, "Decompression"). This class feeds it
// by hand -- the JDK's Inflater keeps the input buffer and counters itself -- and does
// what zlib's interface states: zlib's (RFC 1950) header and Adler-32 check unless
// nowrap, raw DEFLATE (RFC 1951) alone when nowrap, a preset dictionary waited for and
// verified by its Adler-32 id.
package java.util.zip;

import java.nio.ByteBuffer;
import java.nio.ReadOnlyBufferException;
import rontolisp.internal.Inflate;

public class Inflater {

    private Object state;

    private final boolean nowrap;

    private long totalOut;

    // octets handed to the decoder and octets dropped unread from its buffer, since
    // reset: totalIn is their difference less what the decoder still holds
    private long fed;

    private long dropped;

    // the dictionary id a zlib preset dictionary header named, once the header passed
    private boolean dictionaryKnown;

    private int dictionaryId;

    // whether the decoder holds input it cannot use without more
    private boolean stalled;

    public Inflater() {
        this(false);
    }

    public Inflater(boolean nowrap) {
        this.nowrap = nowrap;
        this.state = Inflate.create(nowrap ? 0 : 1);
    }

    private void open() {
        if (state == null) {
            throw new IllegalStateException("Inflater has been closed");
        }
    }

    private void noteDictionary() {
        if (!nowrap && !dictionaryKnown && state != null && Inflate.needsDictionary(state)) {
            dictionaryKnown = true;
            dictionaryId = Inflate.adler(state);
        }
    }

    public void setInput(byte[] b, int off, int len) {
        Inflate.range(b, off, len);
        open();
        replaceInput(b, off, len);
    }

    public void setInput(byte[] b) {
        setInput(b, 0, b.length);
    }

    public void setInput(ByteBuffer buffer) {
        byte[] copy = new byte[buffer.remaining()];
        if (copy.length > 0) {
            buffer.get(buffer.position(), copy, 0, copy.length);
        }
        open();
        replaceInput(copy, 0, copy.length);
    }

    private void replaceInput(byte[] b, int off, int len) {
        int held = Inflate.remaining(state);
        if (held > 0 && !stalled) {
            dropped += held;
            Inflate.drop(state);
        }
        if (len > 0) {
            byte[] copy = new byte[len];
            System.arraycopy(b, off, copy, 0, len);
            Inflate.feed(state, copy);
            fed += len;
        }
        stalled = false;
    }

    public boolean needsInput() {
        if (state == null) {
            return true;
        }
        return stalled || Inflate.remaining(state) == 0;
    }

    public boolean needsDictionary() {
        if (state == null) {
            return false;
        }
        return Inflate.needsDictionary(state);
    }

    public void setDictionary(byte[] b, int off, int len) {
        Inflate.range(b, off, len);
        open();
        byte[] copy = new byte[len];
        System.arraycopy(b, off, copy, 0, len);
        applyDictionary(copy, 0, len);
    }

    public void setDictionary(byte[] b) {
        setDictionary(b, 0, b.length);
    }

    public void setDictionary(ByteBuffer buffer) {
        if (buffer == null) {
            throw new NullPointerException();
        }
        int n = buffer.remaining();
        byte[] copy = new byte[n];
        if (n > 0) {
            buffer.get(buffer.position(), copy, 0, n);
        }
        open();
        applyDictionary(copy, 0, n);
        buffer.position(buffer.limit());
    }

    private void applyDictionary(byte[] b, int off, int len) {
        if (nowrap) {
            return;
        }
        noteDictionary();
        if (!dictionaryKnown) {
            throw new IllegalArgumentException();
        }
        Adler32 adler = new Adler32();
        adler.update(b, off, len);
        if (adler.getValue() != (dictionaryId & 0xFFFFFFFFL)) {
            throw new IllegalArgumentException();
        }
        if (Inflate.needsDictionary(state)) {
            byte[] copy = new byte[len];
            System.arraycopy(b, off, copy, 0, len);
            Inflate.setDictionary(state, copy);
        }
    }

    public int getRemaining() {
        if (state == null) {
            return 0;
        }
        return Inflate.remaining(state);
    }

    public int getTotalIn() {
        open();
        return (int) getBytesRead();
    }

    public long getBytesRead() {
        open();
        return fed - dropped - Inflate.remaining(state);
    }

    public int getTotalOut() {
        open();
        return (int) totalOut;
    }

    public long getBytesWritten() {
        open();
        return totalOut;
    }

    public int inflate(byte[] b, int off, int len) throws DataFormatException {
        Inflate.range(b, off, len);
        open();
        if (len == 0) {
            return 0;
        }
        if (finished()) {
            return 0;
        }
        if (Inflate.needsDictionary(state)) {
            return 0;
        }
        if (Inflate.remaining(state) == 0) {
            return 0;
        }
        Object answer = Inflate.continueDecoding(state, len);
        if (answer instanceof byte[] data) {
            System.arraycopy(data, 0, b, off, data.length);
            totalOut += data.length;
            if (finished()) {
                dictionaryKnown = false;
            }
            if (data.length == 0 && !finished() && !Inflate.needsDictionary(state)) {
                stalled = true;
            }
            return data.length;
        }
        throw new DataFormatException((String) answer);
    }

    public int inflate(byte[] b) throws DataFormatException {
        return inflate(b, 0, b.length);
    }

    public int inflate(ByteBuffer buffer) throws DataFormatException {
        if (buffer == null) {
            throw new NullPointerException();
        }
        if (buffer.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        int n = buffer.remaining();
        byte[] out = new byte[n];
        int k = inflate(out, 0, n);
        if (k > 0) {
            buffer.put(out, 0, k);
        }
        return k;
    }

    public boolean finished() {
        if (state == null) {
            return false;
        }
        if (Inflate.needsDictionary(state)) {
            return false;
        }
        return Inflate.finished(state);
    }

    public int getAdler() {
        open();
        return Inflate.adler(state);
    }

    public void reset() {
        open();
        state = Inflate.create(nowrap ? 0 : 1);
        totalOut = 0;
        fed = 0;
        dropped = 0;
        dictionaryKnown = false;
        dictionaryId = 0;
        stalled = false;
    }

    public void end() {
        state = null;
    }

    public void close() {
        end();
    }
}
