import java.text.*;
import java.util.*;
import java.util.stream.*;

// The number symbols and patterns of every locale a JDK has: how many distinct ones, by field.
public class Syms {
    static String esc(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) b.append(c >= ' ' && c < 127 ? "" + c : String.format("\\%04x", (int) c));
        return b.toString();
    }
    public static void main(String[] args) {
        Locale[] all = Locale.getAvailableLocales();
        System.out.println(all.length + " locales, " + Arrays.stream(all).map(Locale::getLanguage).distinct().count() + " languages");
        TreeMap<String, List<String>> bySyms = new TreeMap<>(), byFmt = new TreeMap<>(), byPat = new TreeMap<>(), byFull = new TreeMap<>(), byMin = new TreeMap<>(), byPct = new TreeMap<>(), byCur = new TreeMap<>();
        for (Locale l : all) {
            DecimalFormatSymbols s = DecimalFormatSymbols.getInstance(l);
            String tag = l.toLanguageTag();
            String fmt = "" + s.getZeroDigit() + s.getGroupingSeparator() + s.getDecimalSeparator();
            String syms = fmt + "|" + s.getMinusSign() + "|" + s.getPercent() + "|" + s.getPerMill() + "|" + s.getInfinity() + "|" + s.getNaN() + "|" + s.getExponentSeparator() + "|" + s.getMonetaryDecimalSeparator() + s.getMonetaryGroupingSeparator();
            String num = ((DecimalFormat) NumberFormat.getNumberInstance(l)).toPattern();
            String integer = ((DecimalFormat) NumberFormat.getIntegerInstance(l)).toPattern();
            String pct = ((DecimalFormat) NumberFormat.getPercentInstance(l)).toPattern();
            String cur = ((DecimalFormat) NumberFormat.getCurrencyInstance(l)).toPattern();
            bySyms.computeIfAbsent(esc(syms), k -> new ArrayList<>()).add(tag);
            byFmt.computeIfAbsent(esc(fmt), k -> new ArrayList<>()).add(tag);
            byPat.computeIfAbsent(esc(num + " _ " + integer), k -> new ArrayList<>()).add(tag);
            byPct.computeIfAbsent(esc(pct), k -> new ArrayList<>()).add(tag);
            byCur.computeIfAbsent(esc(cur), k -> new ArrayList<>()).add(tag);
            byFull.computeIfAbsent(esc(syms + num + integer + pct + cur), k -> new ArrayList<>()).add(tag);
        }
        for (var e : List.of(Map.entry("zero grouping decimal", byFmt), Map.entry("all symbols", bySyms), Map.entry("number _ integer pattern", byPat), Map.entry("percent", byPct), Map.entry("currency", byCur), Map.entry("everything", byFull))) {
            System.out.println("== " + e.getKey() + ": " + e.getValue().size());
            if (e.getValue().size() < 70) for (var f : e.getValue().entrySet()) System.out.println("  " + f.getKey() + "  " + f.getValue().size() + " " + f.getValue().stream().limit(12).collect(Collectors.joining(" ")));
        }
        // the languages whose locales do not all have the language's own
        int differ = 0;
        for (String lang : Arrays.stream(all).map(Locale::getLanguage).distinct().sorted().toList()) {
            DecimalFormatSymbols base = DecimalFormatSymbols.getInstance(Locale.of(lang));
            List<String> odd = new ArrayList<>();
            for (Locale l : all) if (l.getLanguage().equals(lang)) { DecimalFormatSymbols s = DecimalFormatSymbols.getInstance(l); if (s.getZeroDigit() != base.getZeroDigit() || s.getGroupingSeparator() != base.getGroupingSeparator() || s.getDecimalSeparator() != base.getDecimalSeparator()) odd.add(l.toLanguageTag()); }
            if (!odd.isEmpty()) { differ++; System.out.println("  " + lang + ": " + odd); }
        }
        System.out.println(differ + " languages with locales of other separators");
    }
}
