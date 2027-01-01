// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// A date written and read by a pattern of letters. The letters, their presentations
// (text, number, year, month, the three kinds of zone) and the quoting are the class's
// documentation; every other rule is a JDK 25's answer to the probes of
// .todo/artefacts/k87-java-library-java-text-beyond-messageformat/dates (its README maps
// each probe to what it settled): what each letter and count writes, which pattern is
// refused in which words, what the calendar is asked and told and in which order
// (CalTrace: a calendar noting each call), what a text is read as and where a failed
// reading says it failed, the century of a year of two digits, equality, the hash code,
// toString.
// What is not here is refused by name: a number format set, and the name in words (z) of a
// zone other than UTC, GMT and the ids of an offset where only a library the program uses
// gives a pattern naming it (regions). A zone's name is read where it is UTC's or GMT's.
// The numbers are written and read as the format's own number format does (an
// integer format of no grouping), which is made only in a program that asks for it; one
// changed after it was got is not followed. The words are the symbols', never the
// calendar's (a JDK asks the calendar's getDisplayName where the symbols are the locale's
// own). A program holds the week years, the zones, the words and the century of a year of
// two digits where one of its date patterns can name them (weekYears and its neighbours).
// Third-party: the eras' and the zones' names in full are Unicode CLDR data (Unicode-3.0),
// as a running JDK writes it, Copyright (c) 1991-2026 Unicode, Inc. Notice:
// THIRD-PARTY-NOTICES.txt, "Unicode".
package java.text;

import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;

public class SimpleDateFormat extends DateFormat {

    /** The letters of a pattern. */
    private static final String LETTERS = "GyYMLwWDdFEuaHkKhmsSzZX";

    /** The field of DateFormat each letter is, from 'A'. */
    private static final String POSITIONS = "ABBCCMNKDLJJOFEQPGHIRRR";

    /** The field of the calendar each letter is, from 'A'. */
    private static final String FIELDS = "ABBCCDEGFIHHJLLKKMNOPPP";

    private String pattern;

    /** The symbols given, or the locale's own where one was asked for (symbols()). */
    private DateFormatSymbols symbols;

    /** The locale the format was made for: its number format's and its calendar's. */
    private final Locale locale;

    /** The kind of the locale's words (DateFormatSymbols.kind), for a month standing alone and a zone. */
    private final int kind;

    /** Whether the symbols were given, not the locale's own: the eras in full are read with the locale's alone. */
    private boolean given;

    /** The first instant of the hundred years a year of two digits is read in. */
    private long centuryStart;

    /** The year the century starts in, by the format's calendar. */
    private int centuryStartYear;

    /** The pattern's parts: a letter (0 for a text), how many times it stands, the text. */
    private char[] letters;

    private int[] counts;

    private String[] texts;

    private int parts;

    public SimpleDateFormat() {
        this(DateFormat.pattern(SHORT, SHORT, Locale.getDefault(Locale.Category.FORMAT)),
                Locale.getDefault(Locale.Category.FORMAT));
    }

    public SimpleDateFormat(String pattern) {
        this(pattern, Locale.getDefault(Locale.Category.FORMAT));
    }

    public SimpleDateFormat(String pattern, Locale locale) {
        this(pattern, refused(pattern, locale), null, false);
    }

    public SimpleDateFormat(String pattern, DateFormatSymbols formatSymbols) {
        this(pattern, Locale.getDefault(Locale.Category.FORMAT), (DateFormatSymbols) refused(pattern, formatSymbols).clone(),
                true);
    }

    private SimpleDateFormat(String pattern, Locale locale, DateFormatSymbols symbols, boolean given) {
        this.locale = locale;
        this.kind = DateFormatSymbols.kind(locale);
        this.symbols = symbols;
        this.given = given;
        // the locale has words here, so its calendar is this one (Calendar.getInstance
        // would ask the locale for another's name)
        this.calendar = new GregorianCalendar(TimeZone.getDefault(), locale);
        if (numbers()) {
            NumberFormat integers = NumberFormat.getIntegerInstance(locale);
            integers.setGroupingUsed(false);
            this.numberFormat = integers;
        }
        compile(pattern);
        this.pattern = pattern;
        if (centuries()) {
            // the century a year of two digits is read in starts eighty years before now:
            // the year set, which is the calendar's add of eighty years back for every now
            // before the leap day of 2180 and brings no add into a program
            this.calendar.set(Calendar.YEAR, this.calendar.get(Calendar.YEAR) - 80);
            century(this.calendar.getTimeInMillis());
        }
    }

    /** A null pattern, locale or symbols refused before anything is made. */
    private static <T> T refused(String pattern, T given) {
        if (pattern == null || given == null) {
            throw new NullPointerException();
        }
        return given;
    }

    /**
     * Whether the program asks a date format for its number format, which is made then:
     * answered by the compiler.
     */
    private static native boolean numbers();

    /** Whether a date pattern of the program can name a week year: answered by the compiler. */
    private static native boolean weekYears();

    /** Whether one can name a zone or an offset (z, Z, X): answered by the compiler. */
    private static native boolean zones();

    /**
     * Whether the names of the regions are there for the letter z: where the program's own
     * source gives a pattern that may name it, or another class holds them (answered by the
     * compiler).
     */
    private static native boolean regions();

    /** The name of a calendar's zone in its time, short or in full (Calendar.zoneWritten). */
    private static native String region0(Calendar calendar, int kind, boolean full);

    /**
     * Whether one can name a word (G, E, a, three or more of M or L) or the program makes
     * symbols: answered by the compiler.
     */
    private static native boolean words();

    /**
     * Whether the program reads dates and one can name a year of one letter or two, or it
     * asks where the century starts: answered by the compiler.
     */
    private static native boolean centuries();

    // ---- the pattern

    /**
     * Reads a pattern into its parts: a run of one letter, or the text between the
     * letters, a quoted one as it stands and two quotes as one. A letter that is none of
     * the pattern's is refused where it stands, before the run ahead of it is looked at.
     */
    private void compile(String pattern) {
        int length = pattern.length();
        char[] letters = new char[length + 1];
        int[] counts = new int[length + 1];
        String[] texts = new String[length + 1];
        int parts = 0;
        StringBuilder text = new StringBuilder();
        boolean quoted = false;
        char run = 0;
        int count = 0;
        for (int i = 0; i < length; i++) {
            char c = pattern.charAt(i);
            boolean letter = !quoted && (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z');
            if (letter && LETTERS.indexOf(c) < 0) {
                throw new IllegalArgumentException("Illegal pattern character '" + c + "'");
            }
            if (letter && c == run) {
                count++;
                continue;
            }
            if (run != 0) {
                letters[parts] = run;
                counts[parts++] = counted(run, count);
                run = 0;
            }
            if (letter) {
                if (text.length() > 0) {
                    texts[parts++] = text.toString();
                    text.setLength(0);
                }
                run = c;
                count = 1;
            }
            else if (c != '\'') {
                text.append(c);
            }
            else if (i + 1 < length && pattern.charAt(i + 1) == '\'') {
                text.append(c);
                i++;
            }
            else {
                quoted = !quoted;
            }
        }
        if (quoted) {
            throw new IllegalArgumentException("Unterminated quote");
        }
        if (run != 0) {
            letters[parts] = run;
            counts[parts++] = counted(run, count);
        }
        else if (text.length() > 0) {
            texts[parts++] = text.toString();
        }
        this.letters = letters;
        this.counts = counts;
        this.texts = texts;
        this.parts = parts;
    }

    /** A run's count, refused where the letter cannot stand so often. */
    private static int counted(char letter, int count) {
        if (letter == 'X' && count > 3) {
            throw new IllegalArgumentException("invalid ISO 8601 format: length=" + count);
        }
        return count;
    }

    public String toPattern() {
        return pattern;
    }

    public void applyPattern(String pattern) {
        compile(pattern);
        this.pattern = pattern;
    }

    public String toLocalizedPattern() {
        return translated(pattern, LETTERS, symbols().getLocalPatternChars(), false);
    }

    public void applyLocalizedPattern(String pattern) {
        applyPattern(translated(pattern, symbols().getLocalPatternChars(), LETTERS, true));
    }

    /**
     * A pattern with each letter outside quotes that stands in one text of letters
     * replaced by the one at its place in another; reading a localized pattern, a letter
     * that is none of the symbols' is refused, and so is a quote left open.
     */
    private static String translated(String pattern, String from, String to, boolean reading) {
        // the symbols' letters stand for the first of the pattern's own: the others have none
        String own = "GyMdkHmsSEDFwWahKzZ";
        StringBuilder out = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            }
            else if (!quoted && (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z')) {
                int at = reading ? from.indexOf(c) : own.indexOf(c);
                String other = reading ? own : to;
                if (at >= 0 && at < other.length()) {
                    c = other.charAt(at);
                }
                else if (reading) {
                    throw new IllegalArgumentException("Illegal pattern  character '" + c + "'");
                }
            }
            out.append(c);
        }
        if (quoted && reading) {
            throw new IllegalArgumentException("Unfinished quote in pattern");
        }
        return out.toString();
    }

    // ---- the symbols and the century

    public DateFormatSymbols getDateFormatSymbols() {
        return (DateFormatSymbols) symbols().clone();
    }

    /** The symbols given, else the locale's own. */
    private DateFormatSymbols symbols() {
        if (symbols == null) {
            symbols = new DateFormatSymbols(locale);
        }
        return symbols;
    }

    public void setDateFormatSymbols(DateFormatSymbols newFormatSymbols) {
        symbols = (DateFormatSymbols) newFormatSymbols.clone();
        given = true;
    }

    public void set2DigitYearStart(Date startDate) {
        century(startDate.getTime());
    }

    public Date get2DigitYearStart() {
        return new Date(centuryStart);
    }

    /** Keeps where the century starts, and its year as the format's calendar counts it. */
    private void century(long start) {
        centuryStart = start;
        calendar.setTimeInMillis(start);
        centuryStartYear = calendar.get(Calendar.YEAR);
    }

    /** The number format is the format's own: another's numbers are not written. */
    public void setNumberFormat(NumberFormat newNumberFormat) {
        throw new UnsupportedOperationException(
                "SimpleDateFormat.setNumberFormat(NumberFormat) is not supported by the experimental Java subset yet");
    }

    // ---- writing

    public StringBuffer format(Date date, StringBuffer toAppendTo, FieldPosition pos) {
        pos.setEndIndex(0);
        pos.setBeginIndex(0);
        Calendar calendar = this.calendar;
        calendar.setTime(date);
        boolean found = false;
        for (int part = 0; part < parts; part++) {
            char letter = letters[part];
            if (letter == 0) {
                toAppendTo.append(texts[part]);
                continue;
            }
            int begin = toAppendTo.length();
            int at = LETTERS.indexOf(letter);
            write(letter, counts[part], at > 19 ? 0 : calendar.get(FIELDS.charAt(at) - 'A'), toAppendTo);
            if (!found && POSITIONS.charAt(at) - 'A' == pos.getField()) {
                pos.setBeginIndex(begin);
                pos.setEndIndex(toAppendTo.length());
                found = true;
            }
        }
        return toAppendTo;
    }

    /** Writes a letter's part of the date the calendar holds, whose field of the letter has a value. */
    private void write(char letter, int count, int value, StringBuffer out) {
        if (weekYears()) {
            if (letter == 'Y') {
                // the week's year where the calendar has one, else the year
                if (calendar.isWeekDateSupported()) {
                    value = calendar.getWeekYear();
                }
                letter = 'y';
            }
        }
        if (zones()) {
            if (letter == 'z') {
                out.append(regions() ? region0(calendar, kind, count > 3)
                        : Zones.name(calendar.getTimeZone().getID(), kind, count > 3));
                return;
            }
            if (letter == 'Z' || letter == 'X') {
                offset(out, letter, count, calendar.get(Calendar.ZONE_OFFSET) + calendar.get(Calendar.DST_OFFSET));
                return;
            }
        }
        if (words()) {
            if (word(letter, count, value, out)) {
                return;
            }
        }
        switch (letter) {
            case 'y':
                number(out, count == 2 ? value % 100 : value, count);
                break;
            case 'M':
            case 'L':
                number(out, value + 1, count);
                break;
            case 'u':
                number(out, value == Calendar.SUNDAY ? 7 : value - 1, count);
                break;
            case 'k':
                number(out, value == 0 ? calendar.getMaximum(Calendar.HOUR_OF_DAY) + 1 : value, count);
                break;
            case 'h':
                number(out, value == 0 ? calendar.getLeastMaximum(Calendar.HOUR) + 1 : value, count);
                break;
            default:
                number(out, value, count);
        }
    }

    /**
     * Writes a letter's part where it is a word: of the symbols by its number, none past the
     * eras and none where the word is null, a month standing alone the locale's own. Answers
     * whether it is one.
     */
    private boolean word(char letter, int count, int index, StringBuffer out) {
        String[] words;
        switch (letter) {
            case 'G':
                words = symbols().words(0);
                if (index >= words.length) {
                    return true;
                }
                break;
            case 'M':
            case 'L':
                if (count < 3) {
                    return false;
                }
                words = letter == 'L' ? DateFormatSymbols.months(kind, count > 3) : symbols().words(count > 3 ? 1 : 2);
                break;
            case 'E':
                words = symbols().words(count > 3 ? 3 : 4);
                break;
            case 'a':
                words = symbols().words(5);
                break;
            default:
                return false;
        }
        String word = words[index];
        if (word != null) {
            out.append(word);
        }
        return true;
    }

    /** A number in at least so many digits, a minus before them. */
    private static void number(StringBuffer out, int value, int digits) {
        long whole = value;
        if (whole < 0) {
            out.append('-');
            whole = -whole;
        }
        String text = Long.toString(whole);
        for (int i = text.length(); i < digits; i++) {
            out.append('0');
        }
        out.append(text);
    }

    /**
     * An offset in the minutes its milliseconds hold: for Z the sign, the hours and the
     * minutes; for X a Z at no offset at all, else the sign and the hours, with the
     * minutes of two letters, after a colon of three.
     */
    private static void offset(StringBuffer out, char letter, int count, int millis) {
        if (letter == 'X' && millis == 0) {
            out.append('Z');
            return;
        }
        int minutes = millis / 60000;
        out.append(minutes < 0 ? '-' : '+');
        minutes = Math.abs(minutes);
        number(out, minutes / 60, 2);
        if (letter == 'Z' || count > 1) {
            if (letter == 'X' && count > 2) {
                out.append(':');
            }
            number(out, minutes % 60, 2);
        }
    }

    // ---- reading

    public Date parse(String text, ParsePosition pos) {
        int start = pos.getIndex();
        int length = text.length();
        Calendar calendar = this.calendar;
        Reading read = new Reading();
        int at = start;
        for (int part = 0; part < parts; part++) {
            char letter = letters[part];
            if (letter == 0) {
                String literal = texts[part];
                for (int i = 0; i < literal.length(); i++, at++) {
                    if (at >= length || !same(literal.charAt(i), text.charAt(at))) {
                        pos.setErrorIndex(at);
                        return null;
                    }
                }
                continue;
            }
            // the spaces and tabs before a field
            int from = at;
            while (from < length && (text.charAt(from) == ' ' || text.charAt(from) == '\t')) {
                from++;
            }
            if (from >= length) {
                pos.setErrorIndex(at);
                return null;
            }
            int count = counts[part];
            int end;
            if (numeric(letter, count)) {
                // a number that another follows at once is as long as its letters
                int limit = part + 1 < parts && numeric(letters[part + 1], counts[part + 1]) ? at + count : length;
                end = limit > length ? ~from : number(text, from, limit, letter, count, read);
            }
            else {
                end = named(text, at, from, letter, count, read);
            }
            if (end < 0) {
                pos.setErrorIndex(~end);
                return null;
            }
            at = end;
        }
        try {
            calendar.clear();
            read.tell(calendar);
            Date date = calendar.getTime();
            if (centuries()) {
                if (read.ambiguous && date.getTime() < centuryStart) {
                    // the first year of the century, before its first instant: a hundred years on
                    read.values[Calendar.YEAR] += 100;
                    if (weekYears()) {
                        read.values[Calendar.FIELD_COUNT] += 100;
                    }
                    calendar.clear();
                    read.tell(calendar);
                    date = calendar.getTime();
                }
            }
            pos.setIndex(at);
            return date;
        }
        catch (IllegalArgumentException e) {
            // a calendar that is not lenient refused the fields
            pos.setErrorIndex(at);
            return null;
        }
    }

    /**
     * The fields a text named, each with the place it was last read at; where a pattern of
     * the program can name one, a week year after them.
     */
    private static final class Reading {

        final int[] values = new int[SimpleDateFormat.weekYears() ? Calendar.FIELD_COUNT + 1 : Calendar.FIELD_COUNT];

        final int[] places = new int[SimpleDateFormat.weekYears() ? Calendar.FIELD_COUNT + 1 : Calendar.FIELD_COUNT];

        int read;

        /** A year of two digits that is the century's first, whose date decides its century. */
        boolean ambiguous;

        void put(int field, int value) {
            values[field] = value;
            places[field] = ++read;
        }

        /**
         * Sets the fields in the order they were read in, one read again at its later place,
         * then the week date of a week year no year was read after: of the first week and its
         * first day where the text names none.
         */
        void tell(Calendar calendar) {
            for (int place = 1; place <= read; place++) {
                for (int field = 0; field < Calendar.FIELD_COUNT; field++) {
                    if (places[field] == place) {
                        calendar.set(field, values[field]);
                    }
                }
            }
            if (SimpleDateFormat.weekYears()) {
                if (places[Calendar.FIELD_COUNT] > places[Calendar.YEAR]) {
                    int week = places[Calendar.WEEK_OF_YEAR] == 0 ? 1 : values[Calendar.WEEK_OF_YEAR];
                    int day = places[Calendar.DAY_OF_WEEK] == 0 ? calendar.getFirstDayOfWeek() : values[Calendar.DAY_OF_WEEK];
                    if ((day < 1 || day > 7) && calendar.isLenient()) {
                        // a number that is no day's counts on from the week's, Monday 1
                        week += (int) Math.floorDiv(day - 1L, 7L);
                        day = Math.floorMod(day, 7) + 1;
                    }
                    calendar.setWeekDate(values[Calendar.FIELD_COUNT], week, day);
                }
            }
        }
    }

    /** Whether a letter's part is a number. */
    private static boolean numeric(char letter, int count) {
        return "yYwWDdFuHkKhmsS".indexOf(letter) >= 0 || (letter == 'M' || letter == 'L') && count < 3;
    }

    /**
     * Whether a character of a text is the pattern's: itself, or, leniently, any space
     * separator for another.
     */
    private boolean same(char expected, char found) {
        return expected == found || calendar.isLenient() && space(expected) && space(found);
    }

    /**
     * Whether a character is a space separator, by the seventeen there are: the general
     * categories' table would come into a program for them alone.
     */
    private static boolean space(char c) {
        return c == ' ' || c == '\u00a0' || c == '\u1680' || c >= '\u2000' && c <= '\u200a' || c == '\u202f'
                || c == '\u205f' || c == '\u3000';
    }

    /**
     * Reads the number of a letter's part before a limit, as an integer format of no
     * grouping reads it -- a minus, then digits of any script, a number past a long the
     * greatest int -- and keeps its field. Answers where the number ends, or the
     * complement of where the reading failed.
     */
    private int number(String text, int from, int limit, char letter, int count, Reading read) {
        int at = from;
        boolean negative = at < limit && text.charAt(at) == '-';
        if (negative) {
            at++;
        }
        int first = at;
        long whole = 0;
        boolean past = false;
        for (; at < limit; at++) {
            int digit = Character.digit(text.charAt(at), 10);
            if (digit < 0) {
                break;
            }
            if (whole > (Long.MAX_VALUE - digit) / 10) {
                past = true;
            }
            whole = whole * 10 + digit;
        }
        if (at == first) {
            return ~from;
        }
        int value = past ? (negative ? Integer.MIN_VALUE : Integer.MAX_VALUE) : (int) (negative ? -whole : whole);
        Calendar calendar = this.calendar;
        int field = FIELDS.charAt(LETTERS.indexOf(letter)) - 'A';
        if (weekYears()) {
            if (letter == 'Y' && calendar.isWeekDateSupported()) {
                field = Calendar.FIELD_COUNT;
            }
        }
        if (centuries()) {
            if ((letter == 'y' || letter == 'Y') && count <= 2 && at - from == 2
                    && Character.digit(text.charAt(from), 10) >= 0) {
                // two digits and nothing else: a year of the century
                int first2 = centuryStartYear % 100;
                read.ambiguous = value == first2;
                value += centuryStartYear / 100 * 100 + (value < first2 ? 100 : 0);
            }
        }
        if (letter == 'M' || letter == 'L') {
            value--;
        }
        else if (letter == 'u') {
            // Monday is 1 and Sunday 7; another number is the calendar's to read
            if (value >= 1 && value <= 7) {
                value = value % 7 + 1;
            }
        }
        else if (letter == 'k' || letter == 'h') {
            // the hour after the last is the first; one outside is read leniently alone
            int most = (letter == 'k' ? calendar.getMaximum(field) : calendar.getLeastMaximum(field)) + 1;
            if (!calendar.isLenient() && (value < 1 || value > most)) {
                return ~at;
            }
            if (value == most) {
                value = 0;
            }
        }
        read.put(field, value);
        return at;
    }

    /**
     * Reads a part that is no number: a zone, or a word where the field starts, the spaces
     * before it included. Answers where it ends, or the complement of where the reading
     * failed.
     */
    private int named(String text, int at, int from, char letter, int count, Reading read) {
        if (zones()) {
            if (letter == 'z' || letter == 'Z' || letter == 'X') {
                return zone(text, at, from, letter, count, read);
            }
        }
        int end = -1;
        if (words()) {
            end = word(text, at, letter, read);
        }
        return end < 0 ? ~from : end;
    }

    /**
     * Reads the word of a letter's part: the longest of the letter's words that the text
     * goes on with, whatever the case of its letters. Answers where it ends, or -1.
     */
    private int word(String text, int at, char letter, Reading read) {
        DateFormatSymbols symbols = symbols();
        int best = 0;
        int value = 0;
        // the words in full, then the short ones; an era's in full are the locale's own
        for (int which = 0; which < 2; which++) {
            String[] words;
            switch (letter) {
                case 'G':
                    words = which == 0 ? symbols.words(0)
                            : given || kind == 0 ? null : new String[] {"Before Christ", "Anno Domini"};
                    break;
                case 'M':
                    words = symbols.words(1 + which);
                    break;
                case 'L':
                    words = DateFormatSymbols.months(kind, which == 0);
                    break;
                case 'E':
                    words = symbols.words(3 + which);
                    break;
                default:
                    words = which == 0 ? symbols.words(5) : null;
            }
            if (words == null) {
                continue;
            }
            for (int i = 0; i < words.length; i++) {
                String word = words[i];
                if (word != null && word.length() > best && text.regionMatches(true, at, word, 0, word.length())) {
                    best = word.length();
                    value = i;
                }
            }
        }
        if (best == 0) {
            return -1;
        }
        read.put(FIELDS.charAt(LETTERS.indexOf(letter)) - 'A', value);
        return at + best;
    }

    /**
     * Reads a zone: for X a Z or a sign, the hours and as many of the minutes as the
     * letters say; for z and Z an offset of four digits, GMT and an offset after it
     * where the field starts with it (after spaces GMT is a name), or a name. Answers
     * where it ends, or the complement of where the reading failed.
     */
    private int zone(String text, int start, int from, char letter, int count, Reading read) {
        int length = text.length();
        char c = text.charAt(from);
        int at = from + 1;
        int minutes;
        if (letter == 'X') {
            if (c == 'Z') {
                return offset(read, 0, at);
            }
            if (c != '+' && c != '-') {
                return ~at;
            }
            int hours = two(text, at, 23);
            if (hours < 0) {
                return hours;
            }
            at += 2;
            minutes = 0;
            if (count > 1) {
                if (count > 2) {
                    if (at >= length || text.charAt(at) != ':') {
                        return ~at;
                    }
                    at++;
                }
                minutes = two(text, at, 59);
                if (minutes < 0) {
                    return minutes;
                }
                at += 2;
            }
            return offset(read, (c == '-' ? -1 : 1) * (hours * 60 + minutes), at);
        }
        if (c == '+' || c == '-') {
            int hours = two(text, at, 23);
            if (hours < 0) {
                return hours;
            }
            minutes = two(text, at + 2, 59);
            if (minutes < 0) {
                return minutes;
            }
            return offset(read, (c == '-' ? -1 : 1) * (hours * 60 + minutes), at + 4);
        }
        if (text.regionMatches(true, start, "GMT", 0, 3)) {
            at = start + 3;
            if (at >= length || text.charAt(at) != '+' && text.charAt(at) != '-') {
                return offset(read, 0, at);
            }
            // a sign, one or two digits of hours, a colon, two of minutes
            boolean west = text.charAt(at++) == '-';
            int hours = digit(text, at);
            if (hours < 0) {
                return ~at;
            }
            at++;
            int second = digit(text, at);
            if (second >= 0) {
                hours = hours * 10 + second;
                if (hours > 23) {
                    return ~at;
                }
                at++;
            }
            if (at >= length || text.charAt(at) != ':') {
                return ~at;
            }
            minutes = two(text, at + 1, 59);
            if (minutes < 0) {
                return minutes;
            }
            return offset(read, (west ? -1 : 1) * (hours * 60 + minutes), at + 3);
        }
        int end = Zones.read(text, from, kind, calendar);
        return end < 0 ? ~from : end;
    }

    /** Keeps an offset read, in minutes: the zone's and no daylight saving. */
    private static int offset(Reading read, int minutes, int end) {
        read.put(Calendar.ZONE_OFFSET, minutes * 60000);
        read.put(Calendar.DST_OFFSET, 0);
        return end;
    }

    /** The ASCII digit at an index, or -1. */
    private static int digit(String text, int at) {
        char c = at < text.length() ? text.charAt(at) : 0;
        return c >= '0' && c <= '9' ? c - '0' : -1;
    }

    /** The number of two ASCII digits at an index, or the complement of where it is none or past the most. */
    private static int two(String text, int at, int most) {
        int tens = digit(text, at);
        if (tens < 0) {
            return ~at;
        }
        int ones = digit(text, at + 1);
        return ones < 0 || tens * 10 + ones > most ? ~(at + 1) : tens * 10 + ones;
    }

    /** The names of the zones the format writes and reads: a class of its own, for a pattern with a z. */
    private static final class Zones {

        /** Whether an id is UTC's: with the names of Coordinated Universal Time. */
        private static boolean universal(String id) {
            String name = id.startsWith("Etc/") ? id.substring(4) : id;
            return name.equals("UTC") || name.equals("UCT") || name.equals("Universal") || name.equals("Zulu");
        }

        /** Whether an id is GMT's: with the names of Greenwich Mean Time. */
        private static boolean greenwich(String id) {
            String name = id.startsWith("Etc/") ? id.substring(4) : id;
            return name.equals("GMT") || name.equals("GMT0") || name.equals("Greenwich") || name.equals("GMT+0")
                    || name.equals("GMT-0");
        }

        /** Whether an id is a whole number of hours from Greenwich by the tz database's name of it. */
        private static boolean hours(String id) {
            return id.startsWith("Etc/GMT+") || id.startsWith("Etc/GMT-");
        }

        /**
         * The name of a zone's id in a kind of locale, short or in full: UTC's and GMT's,
         * the offset an id of the tz database or of the program's own states. A zone of
         * another id is refused: the names of the regions are not here.
         */
        static String name(String id, int kind, boolean full) {
            if (universal(id)) {
                return full ? (kind == 0 ? "GMT" : "Coordinated Universal Time") : "UTC";
            }
            if (greenwich(id)) {
                return full && kind != 0 ? "Greenwich Mean Time" : "GMT";
            }
            if (hours(id)) {
                // Etc/GMT+5 is five hours behind Greenwich
                String hours = id.substring(8);
                return "GMT" + (id.charAt(7) == '+' ? "-" : "+") + (hours.length() < 2 ? "0" : "") + hours + ":00";
            }
            if (id.length() == 9 && id.startsWith("GMT") && (id.charAt(3) == '+' || id.charAt(3) == '-')
                    && id.charAt(6) == ':') {
                // the id of an offset is its own name
                return id;
            }
            throw new UnsupportedOperationException("the name in words of the time zone " + id
                    + " (z in a library's pattern) is not supported by the experimental Java subset yet");
        }

        /**
         * Reads a name at an index: UTC's and GMT's, each of the calendar's own zone as
         * it is and of another by giving the calendar that zone, and the calendar's own
         * where the tz database names it by its hours. The root's GMT is UTC's name in
         * full, the British one London's, a region's, which is not read. Answers where
         * the name ends, or -1.
         */
        static int read(String text, int at, int kind, Calendar calendar) {
            String id = calendar.getTimeZone().getID();
            if (hours(id) && !greenwich(id)) {
                String own = name(id, kind, false);
                if (text.regionMatches(true, at, own, 0, own.length())) {
                    return at + own.length();
                }
            }
            int length = text.regionMatches(true, at, "UTC", 0, 3) ? 3
                    : kind != 0 && text.regionMatches(true, at, "Coordinated Universal Time", 0, 26) ? 26 : 0;
            if (length > 0) {
                if (!universal(id)) {
                    calendar.setTimeZone(TimeZone.getTimeZone("UTC"));
                }
                return at + length;
            }
            length = text.regionMatches(true, at, "GMT", 0, 3) ? 3
                    : kind != 0 && text.regionMatches(true, at, "Greenwich Mean Time", 0, 19) ? 19 : 0;
            if (length == 0) {
                return -1;
            }
            if (kind == 0) {
                if (!universal(id) && !id.endsWith("Greenwich")) {
                    calendar.setTimeZone(TimeZone.getTimeZone("UTC"));
                }
            }
            else if (!greenwich(id)) {
                if (kind == 2) {
                    return -1;
                }
                calendar.setTimeZone(TimeZone.getTimeZone("GMT"));
            }
            return at + length;
        }
    }

    // ---- equality, a copy, the text

    public int hashCode() {
        return pattern.hashCode();
    }

    /**
     * The same pattern and equal symbols, with what tells two date formats apart: the
     * calendar's week, leniency and zone, and the number format, which the locale stands
     * for where the program asks for none. The century is not compared.
     */
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (obj == null || getClass() != obj.getClass()) {
            return false;
        }
        SimpleDateFormat that = (SimpleDateFormat) obj;
        Calendar mine = calendar;
        Calendar other = that.calendar;
        if (numbers()) {
            if (!numberFormat.equals(that.numberFormat)) {
                return false;
            }
        }
        return mine.getFirstDayOfWeek() == other.getFirstDayOfWeek()
                && mine.getMinimalDaysInFirstWeek() == other.getMinimalDaysInFirstWeek()
                && mine.isLenient() == other.isLenient() && mine.getTimeZone().equals(other.getTimeZone())
                && pattern.equals(that.pattern) && locale.equals(that.locale) && sameWords(that);
    }

    /** Equal symbols: a locale's own are, in a program that makes none. */
    private boolean sameWords(SimpleDateFormat that) {
        if (words()) {
            return symbols().equals(that.symbols());
        }
        return true;
    }

    public Object clone() {
        SimpleDateFormat copy = (SimpleDateFormat) rontolisp.internal.Support.copy(this);
        copy.calendar = (Calendar) calendar.clone();
        if (numbers()) {
            copy.numberFormat = (NumberFormat) numberFormat.clone();
        }
        if (words()) {
            copy.symbols = (DateFormatSymbols) symbols().clone();
        }
        return copy;
    }

    public String toString() {
        return "SimpleDateFormat [locale: \"" + LocaleNames.of(locale) + "\", pattern: \"" + pattern + "\"]\n";
    }
}
