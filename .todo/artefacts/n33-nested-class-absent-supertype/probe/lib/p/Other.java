package p;

public final class Other {

	public static Object kept() {
		return new Outer.Sub();
	}

	public static String hello() {
		return Outer.hello() + " from other";
	}

}
