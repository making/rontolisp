// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// The fields of a calendar and the instant they name. Setting the instant computes its
// fields at once; a set stores a field and computes nothing; a computation finds the
// instant of the fields set since the last one, then every field of the instant
// (computeTime and computeFields, GregorianCalendar's), after which every field counts as
// set, earlier than any later set. Which fields decide is the order they were set in,
// kept here: 0 never set, 1 computed, then 2, 3 .. by the program since. When a
// computation happens, what the fields of an instant are, and what a zone and the week
// pair change are a JDK's answers. So is a calendar that is not lenient (the probe
// StrictCalendar of .todo/artefacts/k87-java-library-java-text-beyond-messageformat/dates):
// equality tells it from a lenient one, a copy keeps it, and what compares two calendars
// reads the instant its fields name leniently; the refusals are GregorianCalendar's.
package java.util;

import java.io.Serializable;

public abstract class Calendar implements Serializable, Cloneable, Comparable<Calendar> {

    public static final int ERA = 0;

    public static final int YEAR = 1;

    public static final int MONTH = 2;

    public static final int WEEK_OF_YEAR = 3;

    public static final int WEEK_OF_MONTH = 4;

    public static final int DATE = 5;

    public static final int DAY_OF_MONTH = 5;

    public static final int DAY_OF_YEAR = 6;

    public static final int DAY_OF_WEEK = 7;

    public static final int DAY_OF_WEEK_IN_MONTH = 8;

    public static final int AM_PM = 9;

    public static final int HOUR = 10;

    public static final int HOUR_OF_DAY = 11;

    public static final int MINUTE = 12;

    public static final int SECOND = 13;

    public static final int MILLISECOND = 14;

    public static final int ZONE_OFFSET = 15;

    public static final int DST_OFFSET = 16;

    public static final int FIELD_COUNT = 17;

    public static final int SUNDAY = 1;

    public static final int MONDAY = 2;

    public static final int TUESDAY = 3;

    public static final int WEDNESDAY = 4;

    public static final int THURSDAY = 5;

    public static final int FRIDAY = 6;

    public static final int SATURDAY = 7;

    public static final int JANUARY = 0;

    public static final int FEBRUARY = 1;

    public static final int MARCH = 2;

    public static final int APRIL = 3;

    public static final int MAY = 4;

    public static final int JUNE = 5;

    public static final int JULY = 6;

    public static final int AUGUST = 7;

    public static final int SEPTEMBER = 8;

    public static final int OCTOBER = 9;

    public static final int NOVEMBER = 10;

    public static final int DECEMBER = 11;

    public static final int UNDECIMBER = 12;

    public static final int AM = 0;

    public static final int PM = 1;

    public static final int ALL_STYLES = 0;

    public static final int SHORT = 1;

    public static final int LONG = 2;

    public static final int NARROW_FORMAT = 4;

    public static final int NARROW_STANDALONE = 32772;

    public static final int SHORT_FORMAT = 1;

    public static final int LONG_FORMAT = 2;

    public static final int SHORT_STANDALONE = 32769;

    public static final int LONG_STANDALONE = 32770;

    protected int[] fields;

    protected boolean[] isSet;

    protected long time;

    protected boolean isTimeSet;

    protected boolean areFieldsSet;

    /**
     * When each field was set: 0 never, 1 by a computation, 2 on in the order the program set
     * them. In a program that can make a calendar that is not lenient (strict), one more
     * after the fields: 1 where this one is not.
     */
    int[] order;

    /** The order the next set gives. */
    int nextOrder;

    /**
     * The offset fields the program set that the last computation kept (1 ZONE_OFFSET, 2
     * DST_OFFSET): the fields of the instant keep them until the zone or the instant is
     * changed.
     */
    int kept;

    /**
     * Why the fields of the instant set last were refused, while no fields stand in their
     * place (GregorianCalendar's): a set that would join them is refused then; a
     * computation asks again.
     */
    String refused;

    private TimeZone zone;

    private int firstDayOfWeek;

    private int minimalDaysInFirstWeek;

    protected Calendar() {
        this(TimeZone.getDefault());
    }

    /**
     * A calendar in a zone, of the default locale's week pair: the United States' weeks,
     * the default where the program sets no other, start on Sunday and their year's first
     * week is the one holding its first day.
     */
    Calendar(TimeZone zone) {
        this(zone, SUNDAY, 1);
        if (rontolisp.internal.Locales.chosen()) {
            int week = weekOf(rontolisp.internal.Locales.format());
            firstDayOfWeek = week / 8;
            minimalDaysInFirstWeek = week % 8;
        }
    }

    /** A calendar in a zone, of a locale's week pair: the one java.time's WeekFields of the locale has. */
    Calendar(TimeZone zone, Locale locale) {
        this(zone, weekOf(locale));
    }

    private Calendar(TimeZone zone, int week) {
        this(zone, week / 8, week % 8);
    }

    private Calendar(TimeZone zone, int firstDayOfWeek, int minimalDaysInFirstWeek) {
        fields = new int[FIELD_COUNT];
        isSet = new boolean[FIELD_COUNT];
        order = new int[strict() ? FIELD_COUNT + 1 : FIELD_COUNT];
        nextOrder = 2;
        this.zone = zone;
        this.firstDayOfWeek = firstDayOfWeek;
        this.minimalDaysInFirstWeek = minimalDaysInFirstWeek;
    }

    // A locale's week pair, the first day by this class's numbers times eight and the least
    // count of days: what WeekFields.of(locale) answers, read where it reads it and with no
    // WeekFields made (its fields would bring java.time's into a program of calendars). A
    // null locale is refused as a JDK refuses it, before the zone, with no message: a JDK's
    // helpful one names its own code.
    private static int weekOf(Locale locale) {
        if (locale == null) {
            throw new NullPointerException();
        }
        if (rontolisp.internal.Locales.foreign()) {
            int week = rontolisp.internal.Locales.week(locale);
            return (week / 8 % 7 + 1) * 8 + week % 8;
        }
        return locale.getCountry().equals("GB") ? MONDAY * 8 + 4 : SUNDAY * 8 + 1;
    }

    public static Calendar getInstance() {
        return new GregorianCalendar();
    }

    public static Calendar getInstance(TimeZone zone) {
        return new GregorianCalendar(zone);
    }

    public static Calendar getInstance(Locale aLocale) {
        return getInstance(TimeZone.getDefault(), aLocale);
    }

    // A JDK counts years otherwise in the Thai language of Thailand and where the locale
    // names a calendar of its own.
    public static Calendar getInstance(TimeZone zone, Locale aLocale) {
        if (aLocale.getLanguage().equals("th") && aLocale.getCountry().equals("TH") || other(aLocale.getUnicodeLocaleType("ca"))) {
            throw new UnsupportedOperationException("Calendar.getInstance of the locale " + aLocale
                    + " is not supported by the experimental Java subset yet");
        }
        return new GregorianCalendar(zone, aLocale);
    }

    private static boolean other(String named) {
        return named != null && !named.equals("gregory") && !named.equals("gregorian");
    }

    public final Date getTime() {
        return new Date(getTimeInMillis());
    }

    public final void setTime(Date date) {
        if (date == null) {
            throw new NullPointerException("date must not be null");
        }
        setTimeInMillis(date.getTime());
    }

    public long getTimeInMillis() {
        if (pending()) {
            if (!isTimeSet) {
                complete();
            }
        }
        return time;
    }

    public void setTimeInMillis(long millis) {
        if (offsets()) {
            if (isTimeSet && areFieldsSet && time == millis) {
                // the instant it has: an offset field the program set stays
                return;
            }
            kept = 0;
        }
        time = millis;
        isTimeSet = true;
        areFieldsSet = false;
        for (int field = 0; field < FIELD_COUNT; field++) {
            isSet[field] = false;
            order[field] = 0;
        }
        nextOrder = 2;
        // the fields of the instant, at once: a set joins them whatever zone is held then
        instantSet();
    }

    /** Computes the fields of an instant just set. */
    void instantSet() {
        computeFields();
        areFieldsSet = true;
    }

    public int get(int field) {
        complete();
        return fields[field];
    }

    public void set(int field, int value) {
        if (refused != null) {
            throw new UnsupportedOperationException(refused);
        }
        fields[field] = value;
        isSet[field] = true;
        order[field] = nextOrder++;
        isTimeSet = false;
        areFieldsSet = false;
    }

    public final void set(int year, int month, int date) {
        set(YEAR, year);
        set(MONTH, month);
        set(DAY_OF_MONTH, date);
    }

    public final void set(int year, int month, int date, int hourOfDay, int minute) {
        set(year, month, date);
        set(HOUR_OF_DAY, hourOfDay);
        set(MINUTE, minute);
    }

    public final void set(int year, int month, int date, int hourOfDay, int minute, int second) {
        set(year, month, date, hourOfDay, minute);
        set(SECOND, second);
    }

    public final boolean isSet(int field) {
        return isSet[field];
    }

    /** The field as if it had never been set. */
    public final void clear(int field) {
        fields[field] = 0;
        isSet[field] = false;
        order[field] = 0;
        isTimeSet = false;
        areFieldsSet = false;
    }

    public final void clear() {
        for (int field = 0; field < FIELD_COUNT; field++) {
            fields[field] = 0;
            isSet[field] = false;
            order[field] = 0;
        }
        nextOrder = 2;
        if (offsets()) {
            kept = 0;
        }
        refused = null;
        isTimeSet = false;
        areFieldsSet = false;
    }

    protected void complete() {
        if (pending()) {
            if (!isTimeSet) {
                computeTime();
                isTimeSet = true;
            }
        }
        if (!areFieldsSet) {
            computeFields();
            areFieldsSet = true;
        }
    }

    protected abstract void computeTime();

    protected abstract void computeFields();

    public TimeZone getTimeZone() {
        return zone;
    }

    public void setTimeZone(TimeZone value) {
        zone = value;
        if (isTimeSet) {
            // nothing set since the last computation: the instant stays and the next
            // computation takes its fields in the zone; a set before it joins the fields as
            // they stand
            areFieldsSet = false;
            if (offsets()) {
                kept = 0;
            }
        }
    }

    /**
     * Whether the program can make a calendar that is not lenient: answered by the compiler,
     * by whether it reaches setLenient.
     */
    static native boolean strict();

    /**
     * Whether the program can set an offset field of a calendar, ZONE_OFFSET or DST_OFFSET,
     * or a date format reads one: answered by the compiler.
     */
    static native boolean offsets();

    /**
     * Whether a calendar of the program can have fields set whose instant is not computed
     * yet: the program reaches a set or a clear, or makes a calendar of its own. Answered by
     * the compiler.
     */
    static native boolean pending();

    public boolean isLenient() {
        if (strict()) {
            return order[FIELD_COUNT] == 0;
        }
        return true;
    }

    public void setLenient(boolean lenient) {
        order[FIELD_COUNT] = lenient ? 0 : 1;
    }

    /**
     * The instant the fields name, read leniently: what equals, hashCode and the comparisons
     * take of a calendar that is not lenient, whose own computation would refuse.
     */
    private long instant() {
        if (!isTimeSet && !isLenient()) {
            Calendar copy = (Calendar) clone();
            copy.setLenient(true);
            return copy.getTimeInMillis();
        }
        return getTimeInMillis();
    }

    /** A calendar of no week dates, as the documentation states the default: GregorianCalendar has them. */
    public boolean isWeekDateSupported() {
        return false;
    }

    public int getWeekYear() {
        throw new UnsupportedOperationException();
    }

    public void setWeekDate(int weekYear, int weekOfYear, int dayOfWeek) {
        throw new UnsupportedOperationException();
    }

    public int getWeeksInWeekYear() {
        throw new UnsupportedOperationException();
    }

    public int getFirstDayOfWeek() {
        return firstDayOfWeek;
    }

    public void setFirstDayOfWeek(int value) {
        int old = firstDayOfWeek;
        firstDayOfWeek = week(value, "first day of the week");
        if (value != old) {
            paired();
        }
    }

    public int getMinimalDaysInFirstWeek() {
        return minimalDaysInFirstWeek;
    }

    public void setMinimalDaysInFirstWeek(int value) {
        int old = minimalDaysInFirstWeek;
        minimalDaysInFirstWeek = week(value, "least count of days of a first week");
        if (value != old) {
            paired();
        }
    }

    /** A value of the week pair, checked. */
    private static int week(int value, String what) {
        if (value < 1 || value > 7) {
            throw new UnsupportedOperationException(
                    "a " + what + " outside 1 to 7 is not supported by the experimental Java subset yet");
        }
        return value;
    }

    /**
     * What a new week pair does to the fields: nothing here (a calendar of the program's own
     * is asked nothing); GregorianCalendar computes them again.
     */
    void paired() {
    }

    public abstract void add(int field, int amount);

    public abstract void roll(int field, boolean up);

    public void roll(int field, int amount) {
        // rolls of one unit, as many as the amount says
        for (; amount > 0; amount--) {
            roll(field, true);
        }
        for (; amount < 0; amount++) {
            roll(field, false);
        }
    }

    public abstract int getMinimum(int field);

    public abstract int getMaximum(int field);

    public abstract int getGreatestMinimum(int field);

    public abstract int getLeastMaximum(int field);

    /** GregorianCalendar's alone: a calendar of the program's own is not asked for its days. */
    public int getActualMinimum(int field) {
        throw actual("getActualMinimum");
    }

    public int getActualMaximum(int field) {
        throw actual("getActualMaximum");
    }

    private static UnsupportedOperationException actual(String name) {
        return new UnsupportedOperationException(name
                + "(int) of a calendar that is no GregorianCalendar is not supported by the experimental Java subset yet");
    }

    public final java.time.Instant toInstant() {
        return java.time.Instant.ofEpochMilli(getTimeInMillis());
    }

    public int compareTo(Calendar anotherCalendar) {
        long one = strict() ? instant() : getTimeInMillis();
        long other = strict() ? anotherCalendar.instant() : anotherCalendar.getTimeInMillis();
        return one < other ? -1 : one == other ? 0 : 1;
    }

    public boolean before(Object when) {
        return when instanceof Calendar that && compareTo(that) < 0;
    }

    public boolean after(Object when) {
        return when instanceof Calendar that && compareTo(that) > 0;
    }

    public boolean equals(Object obj) {
        return obj == this || obj instanceof Calendar that && same(that);
    }

    /** The same instant, week pair and leniency and an equal zone. */
    final boolean same(Calendar that) {
        if (strict()) {
            return isLenient() == that.isLenient() && instant() == that.instant()
                    && firstDayOfWeek == that.firstDayOfWeek && minimalDaysInFirstWeek == that.minimalDaysInFirstWeek
                    && zone.equals(that.zone);
        }
        return getTimeInMillis() == that.getTimeInMillis() && firstDayOfWeek == that.firstDayOfWeek
                && minimalDaysInFirstWeek == that.minimalDaysInFirstWeek && zone.equals(that.zone);
    }

    public int hashCode() {
        // any number equal calendars share: Objects.hash of what equals compares but the leniency
        return Objects.hash(strict() ? instant() : getTimeInMillis(), firstDayOfWeek, minimalDaysInFirstWeek,
                zone.hashCode());
    }

    public Object clone() {
        Calendar copy = (Calendar) rontolisp.internal.Support.copy(this);
        copy.fields = fields.clone();
        copy.isSet = isSet.clone();
        copy.order = order.clone();
        copy.zone = (TimeZone) zone.clone();
        return copy;
    }

    /**
     * What a format's %t reads of a calendar: its fields as rontolisp.internal.Dates.fields
     * answers an instant's, in its own zone, then its milliseconds and its daylight saving's.
     * A copy made lenient is asked, as a JDK asks one: what the program set stays as it set
     * it.
     */
    static long[] formatted(Calendar given) {
        Calendar c = (Calendar) given.clone();
        if (strict()) {
            c.setLenient(true);
        }
        int daylight = c.get(DST_OFFSET);
        return new long[] { c.get(YEAR), c.get(MONTH) + 1, c.get(DATE), c.get(DAY_OF_WEEK) - 1, c.get(HOUR_OF_DAY),
                c.get(MINUTE), c.get(SECOND), c.get(MILLISECOND), (c.get(ZONE_OFFSET) + daylight) / 1000,
                c.get(DAY_OF_YEAR), c.getTimeInMillis(), daylight };
    }

    /**
     * The short name of a calendar's zone in a kind of locale (Conversions.words), its
     * fields those above: the name of its id in the time its daylight saving says, as a
     * custom id names itself; of an id with no name, the zone's own offset in that time.
     */
    static String zoneNamed(Calendar calendar, long[] fields, int kind) {
        TimeZone zone = calendar.getTimeZone();
        String id = zone.namedBy();
        boolean daylight = fields[11] != 0;
        String name = TimeZone.regional() ? zone0(id, kind, false, daylight ? 1 : 0) : fixed0(id, kind, false);
        if (name != null) {
            return name;
        }
        if (id.startsWith("GMT")) {
            return id;
        }
        int offset = (zone.getRawOffset() + (daylight ? zone.getDSTSavings() : 0)) / 1000;
        return NamedZone.custom(offset < 0, Math.abs(offset)).getID();
    }

    /**
     * The name java.text writes of a calendar's zone in a kind of locale, short or in full:
     * a region's in the time java.time names there. The root names the region of a
     * three-letter id by its offset in full too, but those of the tz database's own three
     * (EST, HST, MST). An id with no name is named as a format's %tZ names it.
     */
    static String zoneWritten(Calendar calendar, int kind, boolean full) {
        TimeZone zone = calendar.getTimeZone();
        String id = zone.namedBy();
        boolean daylight = calendar.get(DST_OFFSET) != 0;
        boolean words = full && (kind != 0 || id.equals(zone.getID()) || "EST HST MST".contains(zone.getID()));
        if (TimeZone.regional()) {
            if (zone instanceof RegionZone) {
                daylight = daylight0(daylight, id, Math.floorDiv(calendar.getTimeInMillis(), 1000L));
            }
        }
        String name = TimeZone.regional() ? zone0(id, kind, words, daylight ? 1 : 0) : fixed0(id, kind, words);
        if (name != null) {
            return name;
        }
        // of the fields a format reads, its zone's name asks for the last
        long[] fields = new long[12];
        fields[11] = calendar.get(DST_OFFSET);
        return zoneNamed(calendar, fields, kind);
    }

    /** java.time's short name of a zone, null of one with none, and of a fixed one alone. */
    private static native String zone0(String id, int kind, boolean full, int time);

    private static native String fixed0(String id, int kind, boolean full);

    /** Whether java.time names a region by its daylight time at a second of either. */
    private static native boolean daylight0(boolean daylight, String id, long second);

}
