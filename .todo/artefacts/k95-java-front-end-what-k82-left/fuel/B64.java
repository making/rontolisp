import java.util.Base64;

public class B64 {
	public static void main(String[] args) {
		byte[] data = new byte[300];
		for (int i = 0; i < data.length; i++) {
			data[i] = (byte) (i * 31 + 7);
		}
		long sum = 0;
		for (int r = 0; r < 300; r++) {
			byte[] encoded = Base64.getEncoder().encode(data);
			byte[] decoded = Base64.getDecoder().decode(encoded);
			sum += encoded[r % encoded.length] + decoded[r % decoded.length] + encoded.length;
			String mime = Base64.getMimeEncoder().encodeToString(data);
			sum += Base64.getMimeDecoder().decode(mime).length;
		}
		System.out.println(sum);
	}
}
