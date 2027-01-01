// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// The names of zones in words in the four kinds of locale the library tells apart
// (Texts.kind), as a JDK writes and reads them: of the regions a program holds, the tables
// the compiler gives it (written0, read0; .kb/java-frontend.md, "java.time: the names"),
// and of UTC, GMT and the fixed zones of the tz database, rules. A region's entry holds,
// for each kind, its names of standard time, daylight time and the zone as a whole, short
// and in full, and the spans of seconds where a JDK writes the name of the other time
// than its rules say.
// Third-party: Unicode CLDR data (Unicode-3.0), as a running JDK writes it, Copyright (c)
// 1991-2026 Unicode, Inc. Notice: THIRD-PARTY-NOTICES.txt, "Unicode".
package java.time.format;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Set;

final class ZoneNames {

    private ZoneNames() {
    }

    /**
     * The names the program writes for the regions it holds: the groups of six names a
     * kind of locale writes for a region, each once, separated by \u0001, ended by
     * \u0002, the last by \u0003; then for each region, in the order of their places, the
     * number of its group of each kind (the root, English, British, Canadian), its city,
     * empty where it is the last part of its id, and its spans, separated by \u0001, ended
     * by \u0002. A name is empty where English has the same, and begins with \u0004 where it
     * begins with the region's city.
     */
    private static native String written0();

    /**
     * The names the program reads as the regions it holds, the short ones and those in
     * full: for each region, in the order of their places, its names and \u0002, before a
     * name the kinds of locale it is read in (a mask after '@') and the time (0 standard,
     * 1 daylight, 2 generic; 3 a city of the root's, read as it is, with " (+0)" and with
     * " (+1)"), after it \u0001.
     */
    private static native String shorts0();

    private static native String fulls0();

    /** The place of a region among those the program holds, or -1. */
    private static native int place(String id);

    /** The ids of the regions the program holds, each at its place. */
    private static native String[] held();

    /**
     * The entries of the regions the program holds and the groups of names they number,
     * made the first time a name is asked, and of a table of what length: a session's
     * grows. The last region asked and its entry: a program writes many times of one.
     */
    private static String[][] written;

    private static String[][] groups;

    private static int length;

    private static String last;

    private static String[] entry;

    /**
     * The table of names read last and its characters: a text that is not all ASCII is
     * walked to an index of it.
     */
    private static String table;

    private static char[] characters;

    /** The fields of a table's entry. */
    private static String[] fields(String text, int from, int to) {
        int count = 1;
        for (int i = from; i < to; i++) {
            if (text.charAt(i) == '\u0001') {
                count++;
            }
        }
        String[] fields = new String[count];
        int at = from;
        for (int i = 0; i < count; i++) {
            int end = text.indexOf('\u0001', at);
            end = end < 0 || end > to ? to : end;
            fields[i] = text.substring(at, end);
            at = end + 1;
        }
        return fields;
    }

    /** The entries of a table, from one index to another, each ended by \u0002. */
    private static String[][] entries(String text, int from, int to) {
        int count = 0;
        for (int i = from; i < to; i++) {
            if (text.charAt(i) == '\u0002') {
                count++;
            }
        }
        String[][] entries = new String[count][];
        for (int at = from, n = 0; at < to; n++) {
            int end = text.indexOf('\u0002', at);
            entries[n] = fields(text, at, end);
            at = end + 1;
        }
        return entries;
    }

    /**
     * A region's entry: the numbers of its groups of names and its spans; or null where it
     * is not held.
     */
    private static synchronized String[] written(String id) {
        String text = written0();
        if (length != text.length()) {
            int split = text.indexOf('\u0003');
            groups = entries(text, 0, split);
            written = entries(text, split + 1, text.length());
            length = text.length();
            last = null;
        }
        if (!id.equals(last)) {
            int place = place(id);
            if (place < 0) {
                return null;
            }
            last = id;
            entry = written[place];
        }
        return entry;
    }

    /** The number the digits of a text from one index to another are, a minus before them. */
    private static long number(String text, int from, int to) {
        boolean negative = text.charAt(from) == '-';
        long value = 0;
        for (int i = negative ? from + 1 : from; i < to; i++) {
            value = value * 10 + (text.charAt(i) - '0');
        }
        return negative ? -value : value;
    }

    /** A fixed zone's name: UTC's, GMT's, a fixed zone of the tz database's; or null. */
    private static String fixed(String id, int kind, boolean full) {
        String name = id.startsWith("Etc/") ? id.substring(4) : id;
        if (name.equals("UTC") || name.equals("UCT") || name.equals("Universal") || name.equals("Zulu")) {
            return full ? (kind == 0 ? "GMT" : "Coordinated Universal Time") : "UTC";
        }
        if (name.equals("GMT") || name.equals("GMT0") || name.equals("Greenwich") || name.equals("GMT+0")
                || name.equals("GMT-0")) {
            return full && kind != 0 ? "Greenwich Mean Time" : "GMT";
        }
        if (id.startsWith("Etc/GMT+") || id.startsWith("Etc/GMT-")) {
            // Etc/GMT+5 is five hours behind Greenwich
            String hours = id.substring(8);
            return "GMT" + (id.charAt(7) == '+' ? "-" : "+") + (hours.length() < 2 ? "0" : "") + hours + ":00";
        }
        return null;
    }

    /**
     * A zone's name in a kind of locale, short or in full, of a time (0 standard, 1
     * daylight, 2 the zone as a whole); null for a zone with none.
     */
    static String name(String id, int kind, boolean full, int time) {
        String[] entry = written(id);
        if (entry == null) {
            return fixed(id, kind, full);
        }
        int place = time * 2 + (full ? 1 : 0);
        String name = names(entry, kind)[place];
        if (name.isEmpty()) {
            name = names(entry, 1)[place];
        }
        if (name.isEmpty() || name.charAt(0) != '\u0004') {
            return name;
        }
        String city = entry[4];
        return (city.isEmpty() ? id.substring(id.lastIndexOf('/') + 1) : city) + name.substring(1);
    }

    /** The six names of a region's entry in a kind of locale: its group of them. */
    private static String[] names(String[] entry, int kind) {
        String number = entry[kind];
        return groups[(int) number(number, 0, number.length())];
    }

    /**
     * Whether a JDK writes the name of a zone's daylight time at a second: where its
     * rules say so, but in the spans its entry holds.
     */
    static boolean daylight(ZoneId zone, long second) {
        boolean daylight = zone.getRules().isDaylightSavings(Instant.ofEpochSecond(second));
        String[] entry = written(zone.getId());
        String spans = entry == null ? "" : entry[5];
        for (int at = 0; at < spans.length();) {
            int comma = spans.indexOf(',', at);
            int end = spans.indexOf(',', comma + 1);
            end = end < 0 ? spans.length() : end;
            if (second >= number(spans, at, comma) && (end == comma + 1 || second < number(spans, comma + 1, end))) {
                return !daylight;
            }
            at = end + 1;
        }
        return daylight;
    }

    /**
     * {@link #daylight} of a zone whose rules are not at hand: what they say is given. Its
     * own loop, so that a formatter of java.time is no byte larger for it.
     */
    static boolean daylightWritten(boolean daylight, String id, long second) {
        String[] entry = written(id);
        String spans = entry == null ? "" : entry[5];
        for (int at = 0; at < spans.length();) {
            int comma = spans.indexOf(',', at);
            int end = spans.indexOf(',', comma + 1);
            end = end < 0 ? spans.length() : end;
            if (second >= number(spans, at, comma) && (end == comma + 1 || second < number(spans, comma + 1, end))) {
                return !daylight;
            }
            at = end + 1;
        }
        return daylight;
    }

    /**
     * The longest name in words standing at a position, in the reading's kind of locale,
     * short or in full: its length, the zone it is read as and its time through the
     * arrays given; 0 for none. Of two as long the first is taken; a zone preferred that
     * writes the name is read in place of the one a JDK reads it as.
     */
    static int read(Reading in, int at, boolean full, Set<ZoneId> preferred, String[] zone, int[] time) {
        int texts = rontolisp.internal.Locales.foreign() ? Texts.words(in.texts, in.locale) : in.texts;
        int length = 0;
        if (full && texts != 0 && in.matches(at, "Coordinated Universal Time")) {
            // UTC's name in full is read as Etc/UTC in English
            length = 26;
            zone[0] = "Etc/UTC";
            time[0] = 2;
        }
        char[] read;
        synchronized (ZoneNames.class) {
            String text = full ? fulls0() : shorts0();
            if (text != table) {
                // (a loop: toCharArray is 2.5 KB of a module)
                char[] all = new char[text.length()];
                for (int i = 0; i < all.length; i++) {
                    all[i] = text.charAt(i);
                }
                characters = all;
                table = text;
            }
            read = characters;
        }
        int place = 0;
        for (int i = 0; i < read.length;) {
            char kinds = read[i++];
            if (kinds == '\u0002') {
                place++;
                continue;
            }
            int when = read[i++] - '0';
            boolean same = (kinds >> texts & 1) != 0;
            int end = at;
            for (char c = read[i++]; c != '\u0001'; c = read[i++]) {
                same = same && end < in.length && in.same(in.text.charAt(end), c);
                end++;
            }
            if (same && when == 3) {
                when = in.matches(end, " (+0)") ? 0 : in.matches(end, " (+1)") ? 1 : 2;
                end += when == 2 ? 0 : 5;
            }
            if (same && end - at > length) {
                length = end - at;
                zone[0] = held()[place];
                time[0] = when;
            }
        }
        if (length > 0 && preferred != null) {
            for (ZoneId candidate : preferred) {
                for (int written = 0; written < 3; written++) {
                    String name = name(candidate.getId(), texts, full, written);
                    if (name != null && name.length() == length && in.matches(at, name)) {
                        zone[0] = candidate.getId();
                        return length;
                    }
                }
            }
        }
        return length;
    }
}
