package p;

// An interface whose default method converts the absent class to a present one.
public interface BadFace {

	default Base unused(gone.G g) {
		return g;
	}

}
