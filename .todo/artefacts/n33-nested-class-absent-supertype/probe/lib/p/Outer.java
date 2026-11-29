package p;

public final class Outer {

	public static final String NAME = "outer";

	static int counter = 41;

	public static String hello() {
		return "hello";
	}

	public static int next() {
		return ++counter;
	}

	public static Object trusting() {
		return new Any();
	}

	public static Object based() {
		return new Derived();
	}

	public static String test(Object value) {
		return value instanceof Any ? "any" : "not any";
	}

	public static String deeper() {
		return new Any.Deeper().toString();
	}

	public static String sibling() {
		return new Fine().toString();
	}

	private static final class Any implements org.marks.Trust {

		public String trusted() {
			return "any";
		}

		static final class Deeper {

			@Override
			public String toString() {
				return "deeper";
			}

		}

	}

	static class Sub extends org.marks.Base {

	}

	static final class Derived extends Sub {

	}

	static final class Fine {

		@Override
		public String toString() {
			return "fine";
		}

	}

}
