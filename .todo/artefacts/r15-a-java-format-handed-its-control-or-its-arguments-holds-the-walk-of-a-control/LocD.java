import java.util.*;
import java.text.DecimalFormatSymbols;

// What %d, %s, %x, %,d and %.2f write in every locale a JDK 25 has, beside the root's.
class LocD {
    public static void main(String[] args) {
        String[] controls = { "%d", "%5d", "%05d", "%-5d|", "%+d", "%(d", "% d", "%s", "%S", "%x", "%X", "%o", "%c", "%b", "%B", "%h", "%n", "%%",
                "%,d", "%.2f", "%e", "%g", "%a", "%.0f", "%.3E" };
        Map<String, Set<String>> differs = new TreeMap<>();
        Map<String, Set<Integer>> zeros = new TreeMap<>();
        int n = 0;
        for (Locale l : Locale.getAvailableLocales()) {
            n++;
            zeros.computeIfAbsent(l.getLanguage(), k -> new TreeSet<>()).add((int) DecimalFormatSymbols.getInstance(l).getZeroDigit());
            for (String c : controls) {
                Object arg = switch (c.charAt(c.length() - (c.endsWith("|") ? 2 : 1))) {
                    case 'd', 'x', 'X', 'o' -> c.contains("x") || c.contains("X") || c.contains("o") ? (Object) 1234567 : (Object) (-1234567);
                    case 's', 'S' -> "ab";
                    case 'c' -> 'c';
                    case 'b', 'B' -> true;
                    case 'h' -> "ab";
                    default -> -1234.5678;
                };
                Object[] given = c.equals("%n") || c.equals("%%") ? new Object[0] : new Object[] { arg };
                String its = String.format(l, c, given), root = String.format(Locale.ROOT, c, given);
                if (!its.equals(root)) {
                    differs.computeIfAbsent(c, k -> new TreeSet<>()).add(l.toLanguageTag() + "=" + its);
                }
            }
        }
        System.out.println("locales " + n + " java " + System.getProperty("java.version"));
        for (String c : controls) {
            Set<String> d = differs.getOrDefault(c, Set.of());
            System.out.println(c + ": " + d.size() + " differ" + (d.size() == 0 ? "" : " e.g. " + d.stream().limit(6).toList()));
        }
        TreeSet<String> nonAscii = new TreeSet<>();
        TreeSet<String> mixed = new TreeSet<>();
        for (Map.Entry<String, Set<Integer>> e : zeros.entrySet()) {
            if (e.getValue().size() > 1) mixed.add(e.getKey());
            else if (!e.getValue().contains(48)) nonAscii.add(e.getKey());
        }
        System.out.println("languages all non-ASCII digits " + nonAscii);
        System.out.println("languages of both " + mixed);
        for (String language : mixed) {
            StringBuilder b = new StringBuilder();
            for (Locale l : Locale.getAvailableLocales()) {
                if (l.getLanguage().equals(language)) b.append(' ').append(l.toLanguageTag()).append('=').append(Integer.toHexString(DecimalFormatSymbols.getInstance(l).getZeroDigit()));
            }
            System.out.println("  " + language + b);
        }
    }
}
