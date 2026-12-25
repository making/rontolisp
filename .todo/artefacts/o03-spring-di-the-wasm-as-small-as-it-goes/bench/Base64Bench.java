import java.util.Base64;

public class Base64Bench {

	public static void main(String[] args) {
		byte[] data = new byte[3000];
		for (int i = 0; i < data.length; i++) {
			data[i] = (byte) (i * 31 + (i >> 3));
		}
		long sum = 0;
		for (int round = 0; round < 1500; round++) {
			data[round % data.length]++;
			byte[] text = Base64.getEncoder().encode(data);
			byte[] back = Base64.getMimeDecoder().decode(text);
			byte[] again = Base64.getDecoder().decode(text);
			sum += text[round % text.length] + back[round % back.length] + again.length;
		}
		System.out.println(sum);
	}

}
