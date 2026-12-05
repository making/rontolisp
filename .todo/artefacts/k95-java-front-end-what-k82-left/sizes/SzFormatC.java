public class SzFormatC {
	public static void main(String[] args) {
		System.out.println(String.format("%c %08X", 65 + args.length, args.length));
	}
}
