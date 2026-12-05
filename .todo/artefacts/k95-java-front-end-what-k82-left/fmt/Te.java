// translateEscapes of a character after a backslash that starts no escape.
public class Te {
    static void t(String s) {
        try {
            System.out.println(s.translateEscapes());
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }

    public static void main(String[] args) {
        t("a\\😀b");
        t("a\\qb");
        t("a\\éb");
        t("a\\");
        t("a\\\uD83Db");
        t("\\\uDE00");
        t("\\u0041");
        t("\\9");
    }
}
