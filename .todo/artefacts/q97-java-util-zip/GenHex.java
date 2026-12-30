import java.io.*;
import java.util.*;
import java.util.zip.*;
public class GenHex {
    static String hex(byte[] b) { StringBuilder sb = new StringBuilder(); for (byte x : b) sb.append(String.format("%02x", x & 0xff)); return sb.toString(); }
    static byte[] deflate(byte[] p, boolean nw) { Deflater d = new Deflater(6, nw); d.setInput(p); d.finish(); byte[] o = new byte[p.length+64]; int n = d.deflate(o); d.end(); return Arrays.copyOf(o, n); }
    static byte[] gzip(byte[] p) throws IOException { ByteArrayOutputStream b = new ByteArrayOutputStream(); try (GZIPOutputStream g = new GZIPOutputStream(b)) { g.write(p); } return b.toByteArray(); }
    public static void main(String[] a) throws Exception {
        byte[] plain = "hello hello hello world".getBytes("UTF-8");
        System.out.println("zlib=" + hex(deflate(plain, false)));
        System.out.println("raw=" + hex(deflate(plain, true)));
        System.out.println("gzip1=" + hex(gzip("first".getBytes())));
        System.out.println("gzip2=" + hex(gzip("second".getBytes())));
        System.out.println("gzipEmpty=" + hex(gzip(new byte[0])));
        // fields gzip: FEXTRA(2: A B), FNAME "name\0", FCOMMENT "comment\0", FHCRC
        byte[] body = deflate("fields".getBytes(), true);
        byte[] header = new byte[]{0x1f,(byte)0x8b,8, 4|8|16|2, 1,2,3,4, 7, 3, 5,0, 65,66, 110,97,109,101,0, 99,111,109,109,101,110,116,0};
        CRC32 hc = new CRC32(); hc.update(header); long hv = hc.getValue();
        byte[] full = new byte[header.length+2+body.length+8];
        System.arraycopy(header,0,full,0,header.length);
        full[header.length]=(byte)hv; full[header.length+1]=(byte)(hv>>8);
        System.arraycopy(body,0,full,header.length+2,body.length);
        CRC32 dc = new CRC32(); dc.update("fields".getBytes()); long dv = dc.getValue();
        int base = header.length+2+body.length;
        for (int i=0;i<4;i++) full[base+i]=(byte)(dv>>(8*i));
        for (int i=0;i<4;i++) full[base+4+i]=(byte)(6>>(8*i));
        System.out.println("gzipFields=" + hex(full));
        // preset dict
        byte[] dict = plain;
        Deflater dd = new Deflater(6, false); dd.setDictionary(dict); dd.setInput("hello world hello world".getBytes()); dd.finish();
        byte[] o = new byte[200]; int n = dd.deflate(o); dd.end();
        byte[] dz = Arrays.copyOf(o, n);
        System.out.println("zlibDict=" + hex(dz));
        System.out.println("dictAdler=" + new Adler32().getValue());
        // adler of dict
        Adler32 da = new Adler32(); da.update(dict); System.out.println("dictId=" + da.getValue());
        Adler32 zero = new Adler32(); System.out.println("emptyAdler=" + zero.getValue());
        CRC32 c = new CRC32(); c.update(plain); System.out.println("crcPlain=" + c.getValue());
        Adler32 ca = new Adler32(); ca.update(plain); System.out.println("adlerPlain=" + ca.getValue());
        byte[] big = "abc".getBytes(); CRC32 c2 = new CRC32(); c2.update(big); System.out.println("crcAbc=" + c2.getValue());
        Adler32 a2 = new Adler32(); a2.update(big); System.out.println("adlerAbc=" + a2.getValue());
    }
}
