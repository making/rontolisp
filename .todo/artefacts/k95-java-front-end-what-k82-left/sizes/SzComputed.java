public class SzComputed {
	public static void main(String[] args) {
		String control = args.length > 0 ? args[0] : "%d items";
		System.out.println(String.format(control, args.length));
	}
}
