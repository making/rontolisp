import java.util.Arrays;

// The order getDeclaredClasses() answers member classes in.
public class Members2 {

	static class A {

		static class A1 {
		}

		static class A2 {
		}

		static class A3 {
		}

	}

	static class B {

		static class B1 {
		}

		static class B2 {
		}

		static class B3 {
		}

		static Object use() {
			return new B2();
		}

	}

	static class C {

		static class C1 {
		}

		class C2 {
		}

		interface C3 {
		}

		enum C4 {

			X

		}

	}

	static class D {

		static class D1 {

			static class D11 {
			}

		}

		static class D2 {
		}

	}

	public static void main(String[] args) {
		for (Class<?> c : new Class<?>[] { A.class, B.class, C.class, D.class, D.D1.class, Members2.class }) {
			System.out.println(c.getSimpleName() + " " + Arrays.toString(c.getDeclaredClasses()));
		}
	}

}
