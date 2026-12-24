import java.text.*;
import java.util.*;

// Every character of the basic plane as a pattern's space and as a text's: which stand for
// one another leniently, and which a field skips before a number or accepts as a digit.
public class Spaces {
    public static void main(String[] args) {
        SimpleDateFormat spaced = new SimpleDateFormat("yyyy MM", Locale.US);
        spaced.setTimeZone(TimeZone.getTimeZone("UTC"));
        SimpleDateFormat number = new SimpleDateFormat("yyyy", Locale.US);
        number.setTimeZone(TimeZone.getTimeZone("UTC"));
        StringBuilder forSpace = new StringBuilder();
        StringBuilder asPattern = new StringBuilder();
        StringBuilder skipped = new StringBuilder();
        StringBuilder digits = new StringBuilder();
        int digitCount = 0;
        int agree = 0;
        for (int c = 0; c < 0x10000; c++) {
            if (Character.isSurrogate((char) c)) {
                continue;
            }
            if (c != ' ' && spaced.parse("2024" + (char) c + "07", new ParsePosition(0)) != null) {
                forSpace.append(' ').append(Integer.toHexString(c));
            }
            if (c != ' ' && c != '\'' && !(c >= 'a' && c <= 'z') && !(c >= 'A' && c <= 'Z')) {
                SimpleDateFormat other = new SimpleDateFormat("yyyy" + (char) c + "MM", Locale.US);
                if (other.parse("2024 07", new ParsePosition(0)) != null) {
                    asPattern.append(' ').append(Integer.toHexString(c));
                }
            }
            ParsePosition pos = new ParsePosition(0);
            if (c != '-' && Character.digit(c, 10) < 0 && number.parse((char) c + "2024", pos) != null) {
                skipped.append(' ').append(Integer.toHexString(c));
            }
            pos = new ParsePosition(0);
            Date read = number.parse(String.valueOf((char) c), pos);
            boolean digit = read != null && pos.getIndex() == 1;
            if (digit) {
                digitCount++;
                if (digitCount <= 30) {
                    digits.append(' ').append(Integer.toHexString(c));
                }
            }
            if (digit == (Character.digit(c, 10) >= 0) && digit == Character.isDigit(c)) {
                agree++;
            }
        }
        System.out.println("a text's character for a pattern's space:" + forSpace);
        System.out.println("a pattern's character for a text's space:" + asPattern);
        System.out.println("skipped before a number:" + skipped);
        System.out.println("read as a digit: " + digitCount + " characters, the first" + digits);
        System.out.println("as Character.digit(c, 10) >= 0 and Character.isDigit say: " + agree + " of " + (0x10000 - 2048));
        StringBuilder separators = new StringBuilder();
        for (int c = 0; c < 0x10000; c++) {
            if (Character.getType(c) == Character.SPACE_SEPARATOR) {
                separators.append(' ').append(Integer.toHexString(c));
            }
        }
        System.out.println("the space separators:" + separators);
    }
}
