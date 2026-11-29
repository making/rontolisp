public class F3 {
	static final class Origin {
		int marks = 7;
	}

	static void other(Origin o) {
		System.out.println(o.marks);
	}

	static void clear(Origin origin) {
		origin.marks = 3;
		other(origin);
	}

	public static void main(String[] args) {
		Origin o = new Origin();
		clear(o);
		other(o);
	}
}
