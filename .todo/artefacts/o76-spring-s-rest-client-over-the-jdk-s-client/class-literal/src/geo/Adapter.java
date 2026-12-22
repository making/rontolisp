package geo;

import org.marks.Trust;

// its verification loads Trust: a value of class Any is stored as a Trust
public final class Adapter implements java.io.Serializable {

    private final Trust trust = new Any();

    public static final String KEPT = "kept";

    public static String name() {
        return "adapter";
    }

    public Trust trust() {
        return this.trust;
    }

    static final class Any implements Trust {

        public String trusted() {
            return "any";
        }

    }
}
