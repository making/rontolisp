import java.io.*;
import java.nio.charset.*;

public class Dec {
    public static void main(String[] args) throws IOException {
        CharsetDecoder strict = StandardCharsets.UTF_8.newDecoder();
        InputStreamReader decoded = new InputStreamReader(new ByteArrayInputStream(new byte[] {104, (byte) 0xc3, (byte) 0xa9, (byte) 0xe2, (byte) 0x82}), strict);
        StringBuilder through = new StringBuilder(decoded.getEncoding() + " ");
        try {
            for (int c = decoded.read(); c >= 0; c = decoded.read()) {
                through.append((char) c);
            }
        } catch (IOException e) {
            through.append(" ").append(e);
        }
        Reader replaced = new InputStreamReader(new ByteArrayInputStream(new byte[] {(byte) 0xff, 105, (byte) 0xf0, (byte) 0x9f, (byte) 0x98, (byte) 0x80}), StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPLACE));
        char[] got = new char[8];
        int n = replaced.read(got, 0, 8);
        through.append(" ").append(n).append(" ").append((int) got[0]).append(" ").append(got[1]).append(" ").append((int) got[2]).append(" ").append(replaced.read());
        try {
            new InputStreamReader(new ByteArrayInputStream(new byte[0]), (CharsetDecoder) null);
        } catch (NullPointerException e) {
            through.append(" NPE");
        }
        System.out.println(through);
    }
}
