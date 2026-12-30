import static org.assertj.core.api.Assertions.assertThat;

import java.util.function.Consumer;

public class CharSeq {

    // a text that is no String, as a captured output is
    record Text(String text) implements CharSequence {
        public int length() { return text.length(); }
        public char charAt(int index) { return text.charAt(index); }
        public CharSequence subSequence(int start, int end) { return text.subSequence(start, end); }
        public String toString() { return text; }
    }

    static void tried(String what, Runnable check) {
        try {
            check.run();
            System.out.println(what + ": passed");
        }
        catch (Throwable thrown) {
            System.out.println(what + ": " + thrown.getClass().getName() + ": " + thrown.getMessage().replace("\n", "|"));
        }
    }

    public static void main(String[] args) {
        CharSequence text = new Text("John joined");
        CharSequence none = null;
        tried("contains", () -> assertThat(text).contains("John").contains("John", "joined").doesNotContain("Paul"));
        tried("contains x", () -> assertThat(text).contains("Paul"));
        tried("contains xs", () -> assertThat(text).contains("John", "Paul", "Ringo"));
        tried("not contains", () -> assertThat(text).doesNotContain("John"));
        tried("isEmpty", () -> assertThat(text).isEmpty());
        tried("isNullOrEmpty", () -> assertThat(text).isNullOrEmpty());
        tried("isNotEmpty", () -> assertThat((CharSequence) new Text("")).isNotEmpty());
        tried("isBlank", () -> assertThat(text).isBlank());
        tried("isNotBlank", () -> assertThat((CharSequence) new Text(" ")).isNotBlank());
        tried("hasSize", () -> assertThat(text).hasSize(3));
        tried("hasSizeLessThan", () -> assertThat(text).hasSizeLessThan(3));
        tried("startsWith", () -> assertThat(text).startsWith("joined"));
        tried("endsWith", () -> assertThat(text).endsWith("John"));
        tried("containsSubsequence", () -> assertThat(text).containsSubsequence("joined", "John"));
        tried("containsIgnoringCase", () -> assertThat(text).containsIgnoringCase("PAUL"));
        tried("isEqualToIgnoringCase", () -> assertThat(text).isEqualToIgnoringCase("PAUL"));
        tried("isEqualToIgnoringCase same", () -> assertThat(text).isEqualToIgnoringCase("JOHN JOINED"));
        tried("matches", () -> assertThat(text).matches("[a-z]+"));
        tried("doesNotMatch", () -> assertThat(text).doesNotMatch("John.*"));
        tried("isEqualTo", () -> assertThat(text).isEqualTo("John joined"));
        tried("isEqualTo other", () -> assertThat(text).isEqualTo(new Text("Paul joined")));
        tried("null contains", () -> assertThat(none).contains("John"));
        tried("null isNull", () -> assertThat(none).isNull());
        tried("null isNullOrEmpty", () -> assertThat(none).isNullOrEmpty());
        tried("as", () -> assertThat(text).as("the output").contains("Paul"));
        tried("builder", () -> assertThat(new StringBuilder("abc")).contains("x"));
        tried("builder equal", () -> assertThat(new StringBuilder("abc")).isEqualTo("abc"));
        tried("isSameAs", () -> assertThat(text).isSameAs("John joined"));
        tried("isInstanceOf", () -> assertThat(text).isInstanceOf(String.class));
        tried("satisfies", () -> assertThat(text).satisfies(it -> assertThat(it.length()).isEqualTo(3)));
        tried("lines", () -> assertThat((CharSequence) new Text("a\nb")).contains("c"));
        tried("doesNotStartWith", () -> assertThat(text).doesNotStartWith("John"));
        tried("doesNotEndWith", () -> assertThat(text).doesNotEndWith("joined"));
        System.out.println(assertThat(text).getClass().getName() + " " + assertThat(new StringBuilder("a")).getClass().getName());
    }

}
