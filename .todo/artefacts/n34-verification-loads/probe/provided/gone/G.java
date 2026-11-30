package gone;

// A class the library is compiled against and the program does not have where it runs:
// its superclass and its interface are the library's own.
public class G extends p.Base implements p.Face {

	public static G make() {
		return new G();
	}

	public String name() {
		return "g";
	}

}
