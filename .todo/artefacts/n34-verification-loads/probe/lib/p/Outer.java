package p;

// A class whose nested class fails verification: each is verified apart.
public class Outer {

	public static String run() {
		return "linked";
	}

	public static Object inner() {
		return new Inner();
	}

	static class Inner {

		static Base unused(gone.G g) {
			return g;
		}

	}

}
