public class SzCatch {
	public static void main(String[] args) {
		try {
			System.out.println(Integer.parseInt(args.length > 0 ? args[0] : "x"));
		} catch (IllegalArgumentException e) {
			System.out.println("not a number");
		}
	}
}
