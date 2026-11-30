package p;

// A class whose interface (BadFace) fails verification.
public class WithFace implements BadFace {

	@Override
	public String toString() {
		return "made";
	}

}
