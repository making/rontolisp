import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

public class Wrong {

	public static final class Box {

		int side;

		Box next;

		Box(int side) {
			this.side = side;
		}

		public int twice() {
			return this.side + this.side;
		}

		Box self() {
			return this.next;
		}

	}

	@SuppressWarnings("unchecked")
	public static void main(String[] args) throws Exception {
		Box box = new Box(3);
		// a receiver that is null where a method reference calls the body
		Function<Box, Integer> twice = Box::twice;
		try {
			System.out.println(twice.apply(box));
			System.out.println(twice.apply(box.self()));
		}
		catch (NullPointerException e) {
			System.out.println("npe of a method reference");
		}
		// a receiver an unchecked cast let through
		List<Object> raw = new ArrayList<>();
		raw.add("text");
		List<Box> boxes = (List<Box>) (List<?>) raw;
		try {
			Box wrong = boxes.get(0);
			System.out.println(wrong.twice());
		}
		catch (ClassCastException e) {
			System.out.println("cce of a cast");
		}
		catch (RuntimeException e) {
			System.out.println("another: " + e);
		}
		try {
			System.out.println(boxes.get(0).twice());
		}
		catch (ClassCastException e) {
			System.out.println("cce of a call");
		}
		catch (RuntimeException e) {
			System.out.println("another: " + e);
		}
		// reflection: null and another class's object
		Method method = Box.class.getMethod("twice");
		try {
			System.out.println(method.invoke(box));
			System.out.println(method.invoke(null));
		}
		catch (NullPointerException e) {
			System.out.println("npe of invoke");
		}
		try {
			System.out.println(method.invoke("text"));
		}
		catch (IllegalArgumentException e) {
			System.out.println("iae of invoke");
		}
	}

}
