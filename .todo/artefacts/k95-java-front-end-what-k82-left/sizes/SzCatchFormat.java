public class SzCatchFormat {
	public static void main(String[] args) {
		try {
			System.out.println(String.format("%s %d", "n", args.length));
		} catch (IllegalArgumentException e) {
			System.out.println("refused");
		}
	}
}
