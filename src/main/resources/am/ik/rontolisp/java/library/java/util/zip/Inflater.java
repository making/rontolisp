// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour, RFC 1950-1952 and a JDK 25's answers to probes
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// The decoder the front ends share (rontolisp.internal.Inflate), fed by hand: this class
// counts what goes in and comes out, and words what it is not asked for in its turn.
package java.util.zip;

import java.nio.ByteBuffer;
import java.nio.ReadOnlyBufferException;
import rontolisp.internal.Inflate;

public class Inflater implements AutoCloseable {

    private final int format;

    private Object decoder;

    private boolean ended;

    // the size of the input given last: what the decoder has unread beyond it is the
    // beginning of a unit that an earlier input ended inside
    private int given;

    // the input that is a buffer, or null
    private Supply supply;

    // the octets that went in and came out since the last reset
    private long taken;

    private long made;

    public Inflater() {
        this(Inflate.ZLIB);
    }

    public Inflater(boolean nowrap) {
        this(nowrap ? Inflate.RAW : Inflate.ZLIB);
    }

    // A decompressor of a format of Inflate's: a gzip stream's reads headers and trailers
    // too, its data and its counts running on over the members.
    Inflater(int format) {
        this.format = format;
        this.decoder = Inflate.create(format);
    }

    private void refuseEnded() {
        if (ended) {
            throw new IllegalStateException("Inflater has been closed");
        }
    }

    public void setInput(byte[] input) {
        setInput(input, 0, input.length);
    }

    public void setInput(byte[] input, int off, int len) {
        Inflate.range(input, off, len);
        supply = null;
        give(input, off, len);
    }

    private void give(byte[] input, int off, int len) {
        Inflate.input(decoder, input, off, off + len);
        given = len;
    }

    public void setInput(ByteBuffer input) {
        supply = new BufferSupply(this, java.util.Objects.requireNonNull(input));
    }

    // Input inflate fetches by itself.
    private abstract static class Supply {

        abstract int remaining();

        abstract int inflate(byte[] output, int start, int end) throws DataFormatException;
    }

    // A buffer, whose position says what is read and which the program may move.
    private static final class BufferSupply extends Supply {

        private final Inflater inflater;

        private final ByteBuffer buffer;

        BufferSupply(Inflater inflater, ByteBuffer buffer) {
            this.inflater = inflater;
            this.buffer = buffer;
        }

        int remaining() {
            return buffer.remaining();
        }

        // A piece of the buffer at a time, about what the output has room for.
        int inflate(byte[] output, int start, int end) throws DataFormatException {
            int at = start;
            do {
                byte[] piece = new byte[Math.min(buffer.remaining(), end - at + 512)];
                buffer.get(buffer.position(), piece);
                inflater.give(piece, 0, piece.length);
                try {
                    at += inflater.decode(output, at, end);
                }
                finally {
                    buffer.position(buffer.position() + piece.length - inflater.unread());
                }
            }
            while (inflater.unread() == 0 && buffer.hasRemaining());
            return at - start;
        }
    }

    private int unread() {
        return Math.min(given, Inflate.remaining(decoder));
    }

    public int getRemaining() {
        return supply == null ? unread() : supply.remaining();
    }

    public boolean needsInput() {
        return getRemaining() == 0;
    }

    public boolean needsDictionary() {
        return phase() == Inflate.DICTIONARY;
    }

    // The end of the data: of a gzip member's, before its trailer.
    public boolean finished() {
        int phase = phase();
        return phase == Inflate.END || format == Inflate.GZIP && phase >= Inflate.CHECK;
    }

    // Where the decoder is, in the numbers of Inflate.
    final int phase() {
        return Inflate.phase(decoder);
    }

    public int inflate(byte[] output) throws DataFormatException {
        return inflate(output, 0, output.length);
    }

    public int inflate(byte[] output, int off, int len) throws DataFormatException {
        Inflate.range(output, off, len);
        refuseEnded();
        return supply == null ? decode(output, off, off + len) : supply.inflate(output, off, off + len);
    }

    private int decode(byte[] output, int start, int end) throws DataFormatException {
        int unread = unread();
        int count = Inflate.into(decoder, output, start, end);
        taken += unread - unread();
        if (count < 0) {
            made -= count + 1;
            throw new DataFormatException(Inflate.message(decoder));
        }
        made += count;
        return count;
    }

    public int inflate(ByteBuffer output) throws DataFormatException {
        if (output.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        byte[] octets = new byte[output.remaining()];
        long before = made;
        try {
            return inflate(octets, 0, octets.length);
        }
        finally {
            output.put(octets, 0, (int) (made - before));
        }
    }

    public void setDictionary(byte[] dictionary) {
        setDictionary(dictionary, 0, dictionary.length);
    }

    // A zlib stream names the dictionary it wants by its Adler-32 (RFC 1950, 2.2); a raw
    // one takes any, at any time.
    public void setDictionary(byte[] dictionary, int off, int len) {
        Inflate.range(dictionary, off, len);
        refuseEnded();
        if (format != Inflate.RAW) {
            Adler32 id = new Adler32();
            id.update(dictionary, off, len);
            if (!needsDictionary() || id.getValue() != check()) {
                throw new IllegalArgumentException();
            }
        }
        Inflate.dictionary(decoder, dictionary, off, off + len);
    }

    public void setDictionary(ByteBuffer dictionary) {
        byte[] octets = new byte[dictionary.remaining()];
        dictionary.get(dictionary.position(), octets);
        setDictionary(octets, 0, octets.length);
        dictionary.position(dictionary.limit());
    }

    // The checksum of the format, of what is decoded: a gzip member's is its CRC-32.
    final long check() {
        return Inflate.check(decoder);
    }

    public int getAdler() {
        refuseEnded();
        return (int) check();
    }

    public long getBytesRead() {
        refuseEnded();
        return taken;
    }

    public long getBytesWritten() {
        refuseEnded();
        return made;
    }

    public int getTotalIn() {
        return (int) getBytesRead();
    }

    public int getTotalOut() {
        return (int) getBytesWritten();
    }

    public void reset() {
        refuseEnded();
        decoder = Inflate.create(format);
        given = 0;
        supply = null;
        taken = 0;
        made = 0;
    }

    public void end() {
        ended = true;
        given = 0;
        supply = null;
    }

    public void close() {
        end();
    }
}
