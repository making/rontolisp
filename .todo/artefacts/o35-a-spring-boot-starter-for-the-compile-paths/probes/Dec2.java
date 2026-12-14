import java.io.*;
import java.nio.charset.*;

public class Dec2 {
    public static void main(String[] args) throws IOException {
        for (byte[] input : new byte[][] { {104, 106, (byte) 0xff, 105}, {104, (byte) 0xc3, (byte) 0xa9, (byte) 0xe2, (byte) 0x82} })
        for (int size : new int[] {1, 3, 8}) {
            InputStreamReader decoded = new InputStreamReader(new ByteArrayInputStream(input), StandardCharsets.UTF_8.newDecoder());
            StringBuilder through = new StringBuilder();
            char[] got = new char[size];
            try {
                for (int n = decoded.read(got, 0, size); n >= 0; n = decoded.read(got, 0, size)) {
                    through.append(new String(got, 0, n)).append('|');
                }
            } catch (IOException e) {
                through.append(" ").append(e);
            }
            if (input.length == 4) {
                try {
                    through.append(" then ").append(decoded.read());
                } catch (IOException e) {
                    through.append(" then ").append(e);
                }
            }
            System.out.println(size + " " + through);
        }
    }
}
