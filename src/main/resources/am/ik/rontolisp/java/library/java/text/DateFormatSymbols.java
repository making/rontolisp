// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// The words a SimpleDateFormat writes and reads: the eras, the months and the days of the
// week in full and short, the halves of the day, for the locales the library has
// (java.util.Locale: the root and four English ones). What each array holds, that a
// getter answers a copy and a setter keeps one, which symbols are equal and the words of
// a refusal are a JDK 25's answers to the probes Members, Edges4 and Edges5 of
// .todo/artefacts/k87-java-library-java-text-beyond-messageformat/dates; the hash code is
// our own. The names of the zones are not here (getZoneStrings, setZoneStrings).
// Third-party: Unicode CLDR data (Unicode-3.0), as a running JDK writes it, Copyright (c)
// 1991-2026 Unicode, Inc. Notice: THIRD-PARTY-NOTICES.txt, "Unicode".
package java.text;

import java.io.Serializable;
import java.util.Arrays;
import java.util.Locale;
import rontolisp.internal.Cold;

@Cold
public class DateFormatSymbols implements Serializable, Cloneable {

    private static final String MONTHS =
            "January,February,March,April,May,June,July,August,September,October,November,December,,";

    private static final String SHORT_MONTHS = "Jan,Feb,Mar,Apr,May,Jun,Jul,Aug,Sep,Oct,Nov,Dec,,";

    private static final String BRITISH_MONTHS = "Jan,Feb,Mar,Apr,May,Jun,Jul,Aug,Sept,Oct,Nov,Dec,,";

    private static final String DAYS = ",Sunday,Monday,Tuesday,Wednesday,Thursday,Friday,Saturday,";

    private static final String SHORT_DAYS = ",Sun,Mon,Tue,Wed,Thu,Fri,Sat,";

    private static final String PATTERN_CHARS = "GyMdkHmsSEDFwWahKzZ";

    private String[] eras;

    private String[] months;

    private String[] shortMonths;

    private String[] weekdays;

    private String[] shortWeekdays;

    private String[] ampms;

    private String localPatternChars = PATTERN_CHARS;

    /**
     * The kind of the locale the symbols were made for: what tells symbols of two kinds
     * apart whose words were set the same, as the names of the zones a JDK's hold do.
     */
    private final int kind;

    public DateFormatSymbols() {
        this(Locale.getDefault(Locale.Category.FORMAT));
    }

    public DateFormatSymbols(Locale locale) {
        int kind = kind(locale);
        this.kind = kind;
        eras = kind == 0 ? new String[] {"BCE", "CE"} : new String[] {"BC", "AD"};
        months = months(kind, true);
        shortMonths = months(kind, false);
        weekdays = pieces(kind == 0 ? SHORT_DAYS : DAYS);
        shortWeekdays = pieces(SHORT_DAYS);
        ampms = kind == 2 ? new String[] {"am", "pm"}
                : kind == 3 ? new String[] {"a.m.", "p.m."} : new String[] {"AM", "PM"};
    }

    /**
     * Which words a locale has: 0 the root's (an unknown language's too), 1 English, 2
     * British, 3 Canadian; refused where the program does not carry them. A null locale
     * is refused in a JDK's words.
     */
    static int kind(Locale locale) {
        if (locale == null) {
            throw new NullPointerException("Cannot invoke \"Object.hashCode()\" because \"key\" is null");
        }
        if (rontolisp.internal.Locales.foreign()) {
            int kind = rontolisp.internal.Locales.kind(locale);
            if (kind < 0) {
                throw rontolisp.internal.Locales.refused("the symbols of a date", locale);
            }
            return kind;
        }
        if (locale.getLanguage().isEmpty()) {
            return 0;
        }
        String country = locale.getCountry();
        return country.equals("GB") ? 2 : country.equals("CA") ? 3 : 1;
    }

    /**
     * The months of a kind of locale, in full or short, and an empty thirteenth: the
     * root's are short both ways. The names a month standing alone has are the same.
     */
    static String[] months(int kind, boolean full) {
        return pieces(full && kind != 0 ? MONTHS : kind == 2 ? BRITISH_MONTHS : SHORT_MONTHS);
    }

    /** The pieces of a text, each ended by a comma. */
    private static String[] pieces(String text) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == ',') {
                count++;
            }
        }
        String[] pieces = new String[count];
        int at = 0;
        for (int i = 0; i < count; i++) {
            int end = text.indexOf(',', at);
            pieces[i] = text.substring(at, end);
            at = end + 1;
        }
        return pieces;
    }

    public static Locale[] getAvailableLocales() {
        return new Locale[] {Locale.ROOT, Locale.ENGLISH, Locale.US, Locale.UK, Locale.CANADA};
    }

    public static final DateFormatSymbols getInstance() {
        return getInstance(Locale.getDefault(Locale.Category.FORMAT));
    }

    public static final DateFormatSymbols getInstance(Locale locale) {
        return new DateFormatSymbols(locale);
    }

    public String[] getEras() {
        return eras.clone();
    }

    public void setEras(String[] newEras) {
        eras = newEras.clone();
    }

    public String[] getMonths() {
        return months.clone();
    }

    public void setMonths(String[] newMonths) {
        months = newMonths.clone();
    }

    public String[] getShortMonths() {
        return shortMonths.clone();
    }

    public void setShortMonths(String[] newShortMonths) {
        shortMonths = newShortMonths.clone();
    }

    public String[] getWeekdays() {
        return weekdays.clone();
    }

    public void setWeekdays(String[] newWeekdays) {
        weekdays = newWeekdays.clone();
    }

    public String[] getShortWeekdays() {
        return shortWeekdays.clone();
    }

    public void setShortWeekdays(String[] newShortWeekdays) {
        shortWeekdays = newShortWeekdays.clone();
    }

    public String[] getAmPmStrings() {
        return ampms.clone();
    }

    public void setAmPmStrings(String[] newAmpms) {
        ampms = newAmpms.clone();
    }

    public String[][] getZoneStrings() {
        throw new UnsupportedOperationException(
                "DateFormatSymbols.getZoneStrings() is not supported by the experimental Java subset yet");
    }

    public void setZoneStrings(String[][] newZoneStrings) {
        throw new UnsupportedOperationException(
                "DateFormatSymbols.setZoneStrings(String[][]) is not supported by the experimental Java subset yet");
    }

    public String getLocalPatternChars() {
        return localPatternChars;
    }

    public void setLocalPatternChars(String newLocalPatternChars) {
        // the text itself, a null refused
        localPatternChars = newLocalPatternChars.toString();
    }

    /** The words as they are held, for the format of the package: an index past them is the caller's. */
    String[] words(int which) {
        return which == 0 ? eras
                : which == 1 ? months : which == 2 ? shortMonths : which == 3 ? weekdays : which == 4 ? shortWeekdays : ampms;
    }

    /** Whether the letters of a localized pattern are the pattern's own. */
    boolean plain() {
        return localPatternChars.equals(PATTERN_CHARS);
    }

    public Object clone() {
        // the arrays are never changed in place, so a copy shares them
        return rontolisp.internal.Support.copy(this);
    }

    public int hashCode() {
        return Arrays.hashCode(months) * 31 + Arrays.hashCode(ampms);
    }

    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (obj == null || getClass() != obj.getClass()) {
            return false;
        }
        DateFormatSymbols that = (DateFormatSymbols) obj;
        return kind == that.kind && Arrays.equals(eras, that.eras) && Arrays.equals(months, that.months)
                && Arrays.equals(shortMonths, that.shortMonths) && Arrays.equals(weekdays, that.weekdays)
                && Arrays.equals(shortWeekdays, that.shortWeekdays) && Arrays.equals(ampms, that.ampms)
                && localPatternChars.equals(that.localPatternChars);
    }
}
