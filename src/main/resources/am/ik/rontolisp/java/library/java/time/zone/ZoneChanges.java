// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// The rules of a zone whose offset changes, in numbers: the seconds of its changes in
// order with the offset of the clock and the standard offset before the first and after
// each (a change may be of one of the two alone), and the yearly rules that go on after
// the last change of the clock. A yearly rule counts only past that change, and not at
// all where there is none; an instant's offset is the one the last change at or before
// it turned to, a local date-time's the one of the stretch it is in, or it is in the gap
// or the overlap of one change. All of that, the ends of a gap and of an overlap and
// which neighbour an instant on a change has are a JDK's answers; the hash code is a
// number of ours.
//
// A region of the tz database is read here from the table the compiler made for the
// program (find): the areas the names are shortened by, each ended by a comma, a space,
// for each set of rules the names that have it, each ended by '!', and a space, then
// each set's rules and a space. An area is a name up to its last slash, written in the
// table as one character counted from '#'. A set of rules is numbers in digits of five
// bits, the lowest first, a sixth bit saying more follow: how many offsets it names and
// each of them (in quarters of an hour where it is whole ones), the first the one it
// starts with, on the clock and as its standard; then its changes, as runs of years one
// rule gives, by their first years. A run is the years since the one before begins,
// doubled, and one more where it is a single change; else the years after its first, 0
// for a rule that goes on for good, whose clock follows (the last runs, both of one
// year); then the rule: a month and a day of the week, a day of the month (counted from
// the end past 31), a time of day (in quarters where it is whole ones), and what the
// clock turns to: 0 the standard offset, 1 an hour more, or from 2 on a place among the
// offsets, to which as many as there are of them are added for a new standard offset,
// once for the first of them. A run that ends reads its time from the clock before the
// change, and may change the standard offset alone.
package java.time.zone;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import rontolisp.internal.Cold;

final class ZoneChanges extends ZoneRules {

    /** The region read last, which leads to those before it: few, so they are looked through. */
    private static Region read;

    /** The names of the regions the program holds, and of a table of what length (held). */
    private static String[] held;

    private static int length;

    /** What is being read, and where: one region at a time (find). */
    private static String text;

    private static int next;

    /** The seconds of the changes, in order. */
    private final long[] at;

    /** The offset of the clock before the first change and after each, in seconds. */
    private final long[] walls;

    /** The standard offset before the first change and after each. */
    private final long[] standards;

    private final Yearly[] yearly;

    /** How many changes there are up to the last one of the clock. */
    private final int clocked;

    @Cold
    private ZoneChanges(long[] at, long[] walls, long[] standards, Yearly[] yearly) {
        super(null);
        this.at = at;
        this.walls = walls;
        this.standards = standards;
        this.yearly = yearly;
        int clocked = at.length;
        while (clocked > 0 && walls[clocked] == walls[clocked - 1]) {
            clocked--;
        }
        this.clocked = clocked;
    }

    /**
     * The rules a program states (ZoneRules.of): the changes of the clock and of the
     * standard offset come as two lists, and are one here.
     */
    @Cold
    static ZoneChanges stated(ZoneOffset baseStandard, ZoneOffset baseWall, List<ZoneOffsetTransition> standards,
            List<ZoneOffsetTransition> transitions, List<ZoneOffsetTransitionRule> rules) {
        Yearly[] yearly = new Yearly[rules.size()];
        for (int i = 0; i < yearly.length; i++) {
            yearly[i] = rules.get(i).yearly;
        }
        int all = standards.size() + transitions.size();
        long[] at = new long[all];
        long[] walls = new long[all + 1];
        long[] kept = new long[all + 1];
        walls[0] = baseWall.getTotalSeconds();
        kept[0] = baseStandard.getTotalSeconds();
        int count = 0;
        int clock = 0;
        int standard = 0;
        while (clock < transitions.size() || standard < standards.size()) {
            long clockAt = clock < transitions.size() ? transitions.get(clock).toEpochSecond() : Long.MAX_VALUE;
            long standardAt = standard < standards.size() ? standards.get(standard).toEpochSecond() : Long.MAX_VALUE;
            at[count] = Math.min(clockAt, standardAt);
            walls[count + 1] = clockAt <= standardAt ? transitions.get(clock++).getOffsetAfter().getTotalSeconds()
                    : walls[count];
            kept[count + 1] = standardAt <= clockAt ? standards.get(standard++).getOffsetAfter().getTotalSeconds()
                    : kept[count];
            count++;
        }
        if (count < all) {
            // a change of both at one second is one change
            long[] fewer = new long[count];
            long[] fewerWalls = new long[count + 1];
            long[] fewerKept = new long[count + 1];
            for (int i = 0; i <= count; i++) {
                fewerWalls[i] = walls[i];
                fewerKept[i] = kept[i];
                if (i < count) {
                    fewer[i] = at[i];
                }
            }
            return new ZoneChanges(fewer, fewerWalls, fewerKept, yearly);
        }
        return new ZoneChanges(at, walls, kept, yearly);
    }

    // ---- the table of the program

    /** A region read, by its name. */
    private static final class Region {

        final String name;

        final ZoneRules rules;

        /** The one read before it, or null. */
        final Region before;

        Region(String name, ZoneRules rules, Region before) {
            this.name = name;
            this.rules = rules;
            this.before = before;
        }
    }

    /** The table of the program being compiled, a constant of it. */
    private static native String table0();

    /** A name as the table writes it: its area as the character the head gives it. */
    @Cold
    private static String written(String table, String id) {
        int slash = id.lastIndexOf('/') + 1;
        int head = table.indexOf(' ');
        char area = '#';
        for (int at = 0; slash > 0 && at < head; area++) {
            int end = table.indexOf(',', at);
            if (end - at == slash && table.startsWith(id.substring(0, slash), at)) {
                return area + id.substring(slash);
            }
            at = end + 1;
        }
        return id;
    }

    /** The rules of a region by its name, or null where the program holds none of it. */
    @Cold
    static synchronized ZoneRules find(String id) {
        for (Region known = read; known != null; known = known.before) {
            if (known.name.equals(id)) {
                return known.rules;
            }
        }
        if (place(id) < 0) {
            return null;
        }
        text = table0();
        int set = next;
        // the first rules are after the last name
        for (int mark = 0; mark >= 0; mark = text.indexOf('!', next)) {
            next = mark + 1;
        }
        for (next++; set > 0; set--) {
            next = text.indexOf(' ', next) + 1;
        }
        ZoneRules rules = region(text.indexOf(' ', next));
        read = new Region(id, rules, read);
        return rules;
    }

    /**
     * The place of a region among the names of the program's table, or -1 where it holds
     * none of it; next is how many sets of rules are before the region's then.
     */
    @Cold
    static synchronized int place(String id) {
        String table = table0();
        String name = written(table, id);
        int at = table.indexOf(' ') + 1;
        next = 0;
        for (int place = 0;; place++) {
            int mark = table.indexOf('!', at);
            if (mark < 0) {
                return -1;
            }
            if (mark - at == name.length() && table.startsWith(name, at)) {
                return place;
            }
            at = mark + 1;
            if (table.charAt(at) == ' ') {
                at++;
                next++;
            }
        }
    }

    /**
     * The names of the regions the program holds, read once of a table (a session's
     * grows): the head's areas, then each name up to its '!', which no set of rules has.
     */
    @Cold
    static synchronized String[] held() {
        String table = table0();
        if (length != table.length()) {
            int head = table.indexOf(' ');
            int areas = 0;
            for (int at = 0; at < head; at = table.indexOf(',', at) + 1) {
                areas++;
            }
            String[] area = new String[areas];
            for (int at = 0, i = 0; at < head; at = table.indexOf(',', at) + 1) {
                area[i++] = table.substring(at, table.indexOf(',', at));
            }
            int count = 0;
            for (int i = head; i < table.length(); i++) {
                if (table.charAt(i) == '!') {
                    count++;
                }
            }
            String[] names = new String[count];
            int at = head + 1;
            for (int n = 0; n < count; n++) {
                int end = table.indexOf('!', at);
                char first = table.charAt(at);
                names[n] = first < 'A' ? area[first - '#'] + table.substring(at + 1, end) : table.substring(at, end);
                at = table.charAt(end + 1) == ' ' ? end + 2 : end + 1;
            }
            held = names;
            length = table.length();
        }
        return held;
    }

    /** The names of the regions the program holds, added to a collection. */
    @Cold
    static void names(Collection<String> names) {
        for (String name : held()) {
            names.add(name);
        }
    }

    @Cold
    private static int number() {
        int value = 0;
        for (int shift = 0;; shift += 5) {
            int digit = text.charAt(next++);
            digit -= digit > '\\' ? 37 : 36;
            value |= (digit & 31) << shift;
            if (digit < 32) {
                return value;
            }
        }
    }

    /** The rules that are written up to a place of the text being read. */
    @Cold
    private static ZoneRules region(int end) {
        long[] offsets = new long[number()];
        for (int i = 0; i < offsets.length; i++) {
            int offset = number();
            int size = (offset >>> 2) ^ -(offset >>> 1 & 1);
            offsets[i] = (offset & 1) == 0 ? size * 900 : size;
        }
        long wall = offsets[0];
        if (next == end) {
            return new ZoneRules(ZoneOffset.ofTotalSeconds((int) wall));
        }
        // how many changes the runs make, then each: its second on the clock it is read
        // from, and in the low eight bits what it turns to
        int runs = next;
        int all = 0;
        int lasting = 0;
        while (next < end) {
            if ((number() & 1) == 0) {
                int more = number();
                all += more;
                if (more == 0) {
                    lasting++;
                    number();
                }
            }
            all++;
            number();
            number();
            number();
            number();
        }
        next = runs;
        long[] changes = new long[all];
        Yearly[] yearly = new Yearly[lasting];
        all = 0;
        lasting = 0;
        int year = 1800;
        while (next < end) {
            int run = number();
            year += run >> 1;
            int more = (run & 1) == 1 ? 0 : number();
            boolean lasts = (run & 1) == 0 && more == 0;
            int clock = lasts ? number() : 1;
            int month = number();
            int day = number();
            int time = number();
            int to = number();
            Yearly rule = new Yearly(month % 12 + 1, day > 31 ? 31 - day : day, month / 12,
                    (time & 1) == 0 ? (time >> 1) * 900 : time >> 1, clock);
            if (lasts) {
                yearly[lasting++] = rule;
            }
            for (int of = 0; of <= more; of++) {
                changes[all++] = rule.at(year + of) * 256 + to;
            }
        }
        // in the order they come in, which their clocks give too: the runs are few and
        // each is in order
        for (int i = 1; i < all; i++) {
            long change = changes[i];
            int to = i;
            for (; to > 0 && changes[to - 1] > change; to--) {
                changes[to] = changes[to - 1];
            }
            changes[to] = change;
        }
        long[] walls = new long[all + 1];
        long[] kept = new long[all + 1];
        long standard = wall;
        walls[0] = wall;
        kept[0] = wall;
        for (int i = 0; i < all; i++) {
            int to = (int) (changes[i] & 255);
            long before = wall;
            if (to < 2) {
                wall = standard + to * 3600;
            }
            else {
                to -= 2;
                if (to >= offsets.length) {
                    standard = offsets[to / offsets.length - 1];
                }
                wall = offsets[to % offsets.length];
            }
            changes[i] = (changes[i] >> 8) - before;
            if (i >= all - lasting) {
                // the rules that go on for good make the last changes, in the last run's
                // year
                Yearly rule = yearly[i - all + lasting];
                rule.standard = (int) standard;
                rule.before = (int) before;
                rule.after = (int) wall;
                changes[i] = rule.at(year);
            }
            walls[i + 1] = wall;
            kept[i + 1] = standard;
        }
        return new ZoneChanges(changes, walls, kept, yearly);
    }

    // ---- an instant and a local date-time

    /** Which of the seconds, in order, is the last at or before one: -1 for none. */
    private int last(long second) {
        int low = 0;
        int high = at.length;
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (at[middle] <= second) {
                low = middle + 1;
            }
            else {
                high = middle;
            }
        }
        return low - 1;
    }

    /**
     * The changes the yearly rules make in five years, each its second sixteen times and
     * which rule, after the number of the years since 1970 the middle one is about: kept
     * from the last asked, since a program asks of one year many times over.
     */
    private volatile long[] near;

    /** What near keeps of the five years about one. */
    @Cold
    private static long[] years(Yearly[] yearly, long about) {
        long[] near = new long[1 + 5 * yearly.length];
        near[0] = about;
        int place = 1;
        for (int of = (int) about + 1968; of <= (int) about + 1972; of++) {
            for (int i = 0; i < yearly.length; i++) {
                // past the last year a date has, a change before any the rules count
                near[place++] = of > 999999999 ? Long.MIN_VALUE : yearly[i].at(of) * 16 + i;
            }
        }
        return near;
    }

    /**
     * The change a yearly rule makes that is the last at or before a second, or with
     * next the first after it: its second sixteen times, and which rule; Long.MIN_VALUE
     * where the rules make none there. Every rule makes a change every year, so the two
     * are within a year of the second's.
     */
    private long ruled(long second, boolean next) {
        if (yearly.length == 0 || clocked == 0) {
            return Long.MIN_VALUE;
        }
        long edge = at[clocked - 1];
        if (!next && second <= edge) {
            return Long.MIN_VALUE;
        }
        // years of the calendar's average length are within two days of its own, so this
        // is the year of the second or one beside it, and two years either side hold the
        // year before and the year after the second's
        long about = Math.floorDiv(second > edge ? second : edge, 31556952L);
        long[] near = this.near;
        if (near == null || near[0] != about) {
            near = years(yearly, about);
            this.near = near;
        }
        long found = Long.MIN_VALUE;
        for (int place = 1; place < near.length; place++) {
            long changed = near[place] >> 4;
            if (changed <= edge || (next ? changed <= second : changed > second)) {
                continue;
            }
            if (found == Long.MIN_VALUE || (next ? changed < found >> 4 : changed > found >> 4)) {
                found = near[place];
            }
        }
        return found;
    }

    /** The offset of the clock of a region's rules at a second of the epoch, in seconds. */
    static int wall(ZoneChanges zone, long second) {
        long rule = zone.ruled(second, false);
        return rule != Long.MIN_VALUE ? zone.yearly[(int) (rule & 15)].after : (int) zone.walls[zone.last(second) + 1];
    }

    /**
     * What a local second is in a region: 0 where it has one offset, the third of the
     * numbers; 1 in the gap and 2 in the overlap of a change, whose second and offsets
     * before and after are the three numbers. The changes that can reach it are within
     * eighteen hours.
     */
    static int placed(ZoneChanges zone, long local, long[] change) {
        long bound = local + 64800;
        while (true) {
            long rule = zone.ruled(bound, false);
            if (rule != Long.MIN_VALUE) {
                Yearly by = zone.yearly[(int) (rule & 15)];
                change[0] = rule >> 4;
                change[1] = by.before;
                change[2] = by.after;
            }
            else {
                int place = zone.last(bound);
                change[2] = zone.walls[place + 1];
                if (place < 0) {
                    return 0;
                }
                change[0] = zone.at[place];
                change[1] = zone.walls[place];
            }
            boolean gap = change[1] < change[2];
            if (local >= change[0] + change[gap ? 2 : 1]) {
                return 0;
            }
            if (local >= change[0] + change[gap ? 1 : 2]) {
                return gap ? 1 : 2;
            }
            bound = change[0] - 1;
        }
    }

    // ---- what java.util's zone of a region asks, in numbers

    /** The standard offset of a region's rules at a second of the epoch, in seconds. */
    static int standard(ZoneChanges zone, long second) {
        return (int) zone.standards[zone.last(second) + 1];
    }

    /**
     * The last change at or before a second, into change: its second and the offsets of the
     * clock before and after it; false where there is none.
     */
    static boolean previous(ZoneChanges zone, long second, long[] change) {
        long rule = zone.ruled(second, false);
        if (rule != Long.MIN_VALUE) {
            Yearly by = zone.yearly[(int) (rule & 15)];
            change[0] = rule >> 4;
            change[1] = by.before;
            change[2] = by.after;
            return true;
        }
        int place = zone.last(second);
        if (place < 0) {
            return false;
        }
        change[0] = zone.at[place];
        change[1] = zone.walls[place];
        change[2] = zone.walls[place + 1];
        return true;
    }

    /** Whether no change of the clock is listed at or after a second, and no yearly rule goes on. */
    @Cold
    static boolean quiet(ZoneChanges zone, long second) {
        for (int i = zone.clocked - 1; i >= 0 && zone.at[i] >= second; i--) {
            if (zone.walls[i] != zone.walls[i + 1]) {
                return false;
            }
        }
        return zone.yearly.length == 0;
    }

    /**
     * Whether two regions' rules list the same changes of the clock from a second on, each
     * at the same second to the same offset, and go on by the same yearly rules.
     */
    @Cold
    static boolean same(ZoneChanges one, ZoneChanges other, long second) {
        int i = one.last(second - 1) + 1;
        int j = other.last(second - 1) + 1;
        while (true) {
            while (i < one.clocked && one.walls[i] == one.walls[i + 1]) {
                i++;
            }
            while (j < other.clocked && other.walls[j] == other.walls[j + 1]) {
                j++;
            }
            if (i < one.clocked != j < other.clocked) {
                return false;
            }
            if (i == one.clocked) {
                break;
            }
            if (one.at[i] != other.at[j] || one.walls[i + 1] != other.walls[j + 1]) {
                return false;
            }
            i++;
            j++;
        }
        if (one.yearly.length != other.yearly.length) {
            return false;
        }
        for (int k = 0; k < one.yearly.length; k++) {
            if (!one.yearly[k].same(other.yearly[k])) {
                return false;
            }
        }
        return true;
    }

    /** How many yearly rules a region's rules go on by. */
    @Cold
    static int yearly(ZoneChanges zone) {
        return zone.yearly.length;
    }

    /** The most a region's yearly rules put the clock ahead of standard time, in seconds; 0 for none. */
    @Cold
    static int savings(ZoneChanges zone) {
        int most = 0;
        for (Yearly rule : zone.yearly) {
            most = Math.max(most, rule.after - rule.standard);
        }
        return most;
    }

    public boolean isFixedOffset() {
        return false;
    }

    public ZoneOffset getOffset(Instant instant) {
        return ZoneOffset.ofTotalSeconds(wall(this, instant.getEpochSecond()));
    }

    public ZoneOffset getOffset(LocalDateTime localDateTime) {
        long[] change = new long[3];
        return ZoneOffset.ofTotalSeconds(
                (int) change[placed(this, localDateTime.toEpochSecond(ZoneOffset.UTC), change) == 0 ? 2 : 1]);
    }

    public List<ZoneOffset> getValidOffsets(LocalDateTime localDateTime) {
        long[] change = new long[3];
        int placed = placed(this, localDateTime.toEpochSecond(ZoneOffset.UTC), change);
        ZoneOffset after = ZoneOffset.ofTotalSeconds((int) change[2]);
        return placed == 0 ? List.of(after)
                : placed == 1 ? List.of() : List.of(ZoneOffset.ofTotalSeconds((int) change[1]), after);
    }

    public boolean isValidOffset(LocalDateTime localDateTime, ZoneOffset offset) {
        long[] change = new long[3];
        int placed = placed(this, localDateTime.toEpochSecond(ZoneOffset.UTC), change);
        return placed != 1 && (offset.getTotalSeconds() == change[2]
                || (placed == 2 && offset.getTotalSeconds() == change[1]));
    }

    public ZoneOffsetTransition getTransition(LocalDateTime localDateTime) {
        long[] change = new long[3];
        return placed(this, localDateTime.toEpochSecond(ZoneOffset.UTC), change) == 0 ? null
                : ZoneOffsetTransition.at(change[0], (int) change[1], (int) change[2]);
    }

    public ZoneOffset getStandardOffset(Instant instant) {
        return ZoneOffset.ofTotalSeconds((int) standards[last(instant.getEpochSecond()) + 1]);
    }

    public Duration getDaylightSavings(Instant instant) {
        long second = instant.getEpochSecond();
        return Duration.ofSeconds(wall(this, second) - standards[last(second) + 1]);
    }

    public boolean isDaylightSavings(Instant instant) {
        long second = instant.getEpochSecond();
        return wall(this, second) != standards[last(second) + 1];
    }

    /** A change a yearly rule makes, or null for none. */
    private ZoneOffsetTransition made(long rule) {
        return rule == Long.MIN_VALUE ? null : yearly[(int) (rule & 15)].made(rule >> 4);
    }

    /** The change of the clock that is the first listed from a place on, or back from it. */
    private ZoneOffsetTransition listed(int place, int step) {
        while (place >= 0 && place < clocked && walls[place] == walls[place + 1]) {
            place += step;
        }
        return place < 0 || place >= clocked ? null
                : ZoneOffsetTransition.at(at[place], (int) walls[place], (int) walls[place + 1]);
    }

    public ZoneOffsetTransition nextTransition(Instant instant) {
        long second = instant.getEpochSecond();
        ZoneOffsetTransition listed = listed(last(second) + 1, 1);
        return listed != null ? listed : made(ruled(second, true));
    }

    public ZoneOffsetTransition previousTransition(Instant instant) {
        // a change is on a whole second: one on the instant's own is before a later nano
        long second = instant.getNano() > 0 ? instant.getEpochSecond() : instant.getEpochSecond() - 1;
        long rule = ruled(second, false);
        return rule != Long.MIN_VALUE ? made(rule) : listed(last(second) < clocked ? last(second) : clocked - 1, -1);
    }

    public List<ZoneOffsetTransition> getTransitions() {
        List<ZoneOffsetTransition> changes = new ArrayList<>();
        for (int i = 0; i < clocked; i++) {
            if (walls[i] != walls[i + 1]) {
                changes.add(listed(i, 1));
            }
        }
        return List.copyOf(changes);
    }

    public List<ZoneOffsetTransitionRule> getTransitionRules() {
        List<ZoneOffsetTransitionRule> rules = new ArrayList<>();
        for (Yearly rule : yearly) {
            rules.add(new ZoneOffsetTransitionRule(rule));
        }
        return List.copyOf(rules);
    }

    @Cold
    private static boolean same(long[] a, long[] b) {
        boolean same = a.length == b.length;
        for (int i = 0; same && i < a.length; i++) {
            same = a[i] == b[i];
        }
        return same;
    }

    @Cold
    public boolean equals(Object other) {
        if (!(other instanceof ZoneChanges that) || !same(that.at, at) || !same(that.walls, walls)
                || !same(that.standards, standards) || that.yearly.length != yearly.length) {
            return false;
        }
        for (int i = 0; i < yearly.length; i++) {
            if (!that.yearly[i].same(yearly[i])) {
                return false;
            }
        }
        return true;
    }

    @Cold
    public int hashCode() {
        int hash = at.length * 31 + yearly.length;
        for (int i = 0; i < at.length; i++) {
            hash = hash * 31 + Long.hashCode(at[i] + walls[i + 1]);
        }
        return hash * 31 + Long.hashCode(walls[0] ^ standards[at.length] << 20);
    }

    @Cold
    public String toString() {
        return "ZoneRules[currentStandardOffset=" + ZoneOffset.ofTotalSeconds((int) standards[at.length]).getId()
                + "]";
    }
}
