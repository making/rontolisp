public class Main {

	static void tried(String what, java.util.function.Supplier<Object> made) {
		try {
			System.out.println(what + ": " + made.get());
		}
		catch (NoClassDefFoundError error) {
			System.out.println(what + ": " + error.getClass().getName() + ": " + error.getMessage());
		}
	}

	public static void main(String[] args) {
		System.out.println(p.Outer.hello() + " " + p.Outer.NAME + " " + p.Outer.next());
		tried("trusting", () -> p.Outer.trusting());
		tried("trusting again", () -> p.Outer.trusting());
		tried("based", () -> p.Outer.based());
		tried("test", () -> p.Outer.test("x"));
		tried("deeper", () -> p.Outer.deeper());
		tried("other", () -> p.Other.kept());
		tried("other hello", () -> p.Other.hello());
		tried("sibling", () -> p.Outer.sibling());
		System.out.println(p.Outer.class.getName());
	}

}
