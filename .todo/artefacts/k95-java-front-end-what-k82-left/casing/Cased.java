import java.util.Locale;
import java.util.Random;

// String.toUpperCase and toLowerCase of every code point, of words and of seeded texts:
// a sum of what each answers, and the answers that are several characters.
public class Cased {
    static String hex(String text) {
        StringBuilder hex = new StringBuilder();
        text.codePoints().forEach(c -> hex.append(Integer.toHexString(c)).append('.'));
        return hex.toString();
    }

    static long sum(long sum, String text) {
        int[] codes = text.codePoints().toArray();
        for (int code : codes) {
            sum = sum * 31 + code;
        }
        return sum * 31 + codes.length;
    }

    public static void main(String[] args) {
        long upper = 0;
        long lower = 0;
        StringBuilder several = new StringBuilder();
        for (int code = 0; code <= Character.MAX_CODE_POINT; code++) {
            if (code >= Character.MIN_SURROGATE && code <= Character.MAX_SURROGATE) {
                continue;
            }
            String text = Character.toString(code);
            String up = text.toUpperCase();
            String low = text.toLowerCase();
            upper = sum(upper, up);
            lower = sum(lower, low);
            if (up.codePointCount(0, up.length()) != 1) {
                several.append(Integer.toHexString(code)).append('>').append(hex(up)).append(' ');
            }
            if (low.codePointCount(0, low.length()) != 1) {
                several.append(Integer.toHexString(code)).append("<").append(hex(low)).append(' ');
            }
        }
        IO.println(upper + " " + lower);
        IO.println(several);
        String[] words = { "straße", "Maße und Gewichte", "ŉ", "ǰ", "ﬁn ﬂag oﬃce", "İstanbul", "ISTANBUL", "ᾳδω", "ᾼΔΩ", "ΐ ΰ", "և",
                "ẖẗẘẙẚ", "ὐὒὔὖ", "abc", "", "ÿ", "µ", "ǆ ǅ Ǆ", "ß", "ßß", "aßb", "ßa", "aß", "\ud83d\ude00ß\ud83d\ude00" };
        StringBuilder line = new StringBuilder();
        for (String word : words) {
            line.append(word.toUpperCase()).append('|').append(word.toLowerCase()).append('|')
                .append(word.toUpperCase(Locale.ROOT)).append('|').append(word.toLowerCase(Locale.ENGLISH)).append('|')
                .append(word.toUpperCase().toLowerCase()).append("; ");
        }
        IO.println(line);
        // seeded texts over an alphabet of plain and special characters
        String alphabet = "abcXYZ ß.ŉǰΐΰևẖὐὒᾀᾈᾳᾼῒῼﬀﬃﬆﬓİIiσΣéÉ中\ud83d\ude00";
        int[] letters = alphabet.codePoints().toArray();
        Random random = new Random(7);
        long texts = 0;
        for (int round = 0; round < 3000; round++) {
            StringBuilder text = new StringBuilder();
            int length = random.nextInt(12);
            for (int i = 0; i < length; i++) {
                text.appendCodePoint(letters[random.nextInt(letters.length)]);
            }
            String made = text.toString().replace("Σ", "σ");
            texts = sum(sum(texts, made.toUpperCase()), made.toLowerCase());
        }
        IO.println(texts);
        IO.println("Σ: " + "ΟΔΟΣ".toLowerCase() + " " + "ΑΣ ΑΣΑ Σ".toLowerCase());
    }
}
