// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package javax.lang.model;

import java.util.Set;

// The versions of the source language, one a feature release, and what each takes as an
// identifier, a name or a keyword: the program runs as JDK 25 answers.
public enum SourceVersion {

    RELEASE_0, RELEASE_1, RELEASE_2, RELEASE_3, RELEASE_4, RELEASE_5, RELEASE_6, RELEASE_7, RELEASE_8, RELEASE_9,
    RELEASE_10, RELEASE_11, RELEASE_12, RELEASE_13, RELEASE_14, RELEASE_15, RELEASE_16, RELEASE_17, RELEASE_18,
    RELEASE_19, RELEASE_20, RELEASE_21, RELEASE_22, RELEASE_23, RELEASE_24, RELEASE_25;

    // the keywords of JLS 3.9 and the literals of 3.10.3 and 3.10.8 every version has
    private static final Set<String> KEYWORDS = Set.of("abstract", "boolean", "break", "byte", "case", "catch", "char",
            "class", "const", "continue", "default", "do", "double", "else", "extends", "final", "finally", "float",
            "for", "goto", "if", "implements", "import", "instanceof", "int", "interface", "long", "native", "new",
            "package", "private", "protected", "public", "return", "short", "static", "super", "switch",
            "synchronized", "this", "throw", "throws", "transient", "try", "void", "volatile", "while", "true",
            "false", "null");

    public static SourceVersion latest() {
        return RELEASE_25;
    }

    public static SourceVersion latestSupported() {
        return RELEASE_25;
    }

    /** Whether the characters are those of an identifier, a keyword among them. */
    public static boolean isIdentifier(CharSequence name) {
        String text = name.toString();
        if (text.isEmpty() || !Character.isJavaIdentifierStart(text.codePointAt(0))) {
            return false;
        }
        for (int at = Character.charCount(text.codePointAt(0)); at < text.length();) {
            int point = text.codePointAt(at);
            if (!Character.isJavaIdentifierPart(point)) {
                return false;
            }
            at += Character.charCount(point);
        }
        return true;
    }

    public static boolean isName(CharSequence name) {
        return isName(name, latest());
    }

    /** Whether the characters are identifiers joined by periods, none a keyword. */
    public static boolean isName(CharSequence name, SourceVersion version) {
        String text = name.toString();
        int from = 0;
        while (true) {
            int period = text.indexOf('.', from);
            String part = period < 0 ? text.substring(from) : text.substring(from, period);
            if (!isIdentifier(part) || isKeyword(part, version)) {
                return false;
            }
            if (period < 0) {
                return true;
            }
            from = period + 1;
        }
    }

    public static boolean isKeyword(CharSequence s) {
        return isKeyword(s, latest());
    }

    /** Whether the characters are a keyword of the version or a literal that is a word. */
    public static boolean isKeyword(CharSequence s, SourceVersion version) {
        String word = s.toString();
        return switch (word) {
            case "strictfp" -> version.compareTo(RELEASE_2) >= 0;
            case "assert" -> version.compareTo(RELEASE_4) >= 0;
            case "enum" -> version.compareTo(RELEASE_5) >= 0;
            case "_" -> version.compareTo(RELEASE_9) >= 0;
            default -> KEYWORDS.contains(word);
        };
    }
}
