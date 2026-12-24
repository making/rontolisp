// Class tests of one reference: a chain of instanceof, an interface's method (a dispatcher's arms), and reads through
// a local a loop assigns.
public class TestBench {

	interface Shape {

		int sides();

	}

	static final class Circle implements Shape {

		final int r;

		Circle(int r) {
			this.r = r;
		}

		public int sides() {
			return 0;
		}

	}

	static final class Square implements Shape {

		final int s;

		Square(int s) {
			this.s = s;
		}

		public int sides() {
			return 4;
		}

	}

	static final class Rect implements Shape {

		final int w;

		final int h;

		Rect(int w, int h) {
			this.w = w;
			this.h = h;
		}

		public int sides() {
			return 4;
		}

	}

	static final class Tri implements Shape {

		final int b;

		final int h;

		Tri(int b, int h) {
			this.b = b;
			this.h = h;
		}

		public int sides() {
			return 3;
		}

	}

	// four tests of one reference, the last arm behind three that failed
	static int area(Object s) {
		if (s instanceof Circle c) {
			return 3 * c.r * c.r;
		}
		if (s instanceof Square q) {
			return q.s * q.s;
		}
		if (s instanceof Rect r) {
			return r.w * r.h;
		}
		if (s instanceof Tri t) {
			return t.b * t.h / 2;
		}
		return 0;
	}

	public static void main(String[] args) {
		Object[] things = new Object[64];
		for (int i = 0; i < things.length; i++) {
			things[i] = switch (i % 5) {
				case 0 -> new Circle(i);
				case 1 -> new Square(i);
				case 2 -> new Rect(i, 2);
				case 3 -> new Tri(i, 4);
				default -> "none";
			};
		}
		long sum = 0;
		for (int round = 0; round < 400000; round++) {
			for (Object thing : things) {
				sum += area(thing);
				if (thing instanceof Shape shape) {
					sum += shape.sides();
				}
			}
		}
		System.out.println(sum);
	}

}
