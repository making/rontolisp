// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// A text chosen by the interval a number falls in. What the specification leaves open is
// a JDK 25's answers to probes (.todo/artefacts of k87, Choices.java and
// ChoicePatterns.java), in our own terms: a pattern's parts are split at an unquoted '|';
// a part's number is read up to '#', '<' or '≤', a '|' in it dropped, '∞' and
// "-∞" the infinities and any other text a double as Double.parseDouble reads it; a
// part with no such character is no part. A limit is written back as itself with '#'
// where it is nearer a whole number than the double below it, else as that double with
// '<'; an infinity with '<'. The hash code is the count of the limits, exclusive-or'ed
// with the last text's.
package java.text;

import java.util.Arrays;
import rontolisp.internal.Cold;

public class ChoiceFormat extends NumberFormat {

    private double[] choiceLimits;

    private String[] choiceFormats;

    public ChoiceFormat(String newPattern) {
        applyPattern(newPattern);
    }

    public ChoiceFormat(double[] limits, String[] formats) {
        setChoices(limits, formats);
    }

    public void applyPattern(String newPattern) {
        double[] limits = new double[newPattern.length() / 2 + 1];
        String[] formats = new String[limits.length];
        int count = 0;
        StringBuilder number = new StringBuilder();
        StringBuilder text = new StringBuilder();
        boolean inText = false;
        boolean quoted = false;
        double limit = 0;
        for (int i = 0; i < newPattern.length(); i++) {
            char c = newPattern.charAt(i);
            if (c == '\'') {
                if (i + 1 < newPattern.length() && newPattern.charAt(i + 1) == '\'') {
                    (inText ? text : number).append(c);
                    i++;
                }
                else {
                    quoted = !quoted;
                }
            }
            else if (quoted) {
                (inText ? text : number).append(c);
            }
            else if (!inText && (c == '#' || c == '<' || c == '≤')) {
                if (number.length() == 0) {
                    throw new IllegalArgumentException("Each interval must contain a number before a format");
                }
                String written = number.toString();
                double value = written.equals("∞") ? Double.POSITIVE_INFINITY
                        : written.equals("-∞") ? Double.NEGATIVE_INFINITY : Double.parseDouble(written);
                limit = c == '<' ? nextDouble(value) : value;
                if (count > 0 && limit <= limits[count - 1]) {
                    throw new IllegalArgumentException("Incorrect order of intervals, must be in ascending order");
                }
                number.setLength(0);
                inText = true;
            }
            else if (c == '|') {
                if (inText) {
                    limits[count] = limit;
                    formats[count] = text.toString();
                    count++;
                    text.setLength(0);
                    inText = false;
                }
            }
            else {
                (inText ? text : number).append(c);
            }
        }
        if (inText) {
            limits[count] = limit;
            formats[count] = text.toString();
            count++;
        }
        this.choiceLimits = Arrays.copyOf(limits, count);
        this.choiceFormats = Arrays.copyOf(formats, count);
    }

    @Cold
    public String toPattern() {
        StringBuilder pattern = new StringBuilder();
        for (int i = 0; i < choiceLimits.length; i++) {
            if (i > 0) {
                pattern.append('|');
            }
            double limit = choiceLimits[i];
            if (Double.isInfinite(limit)) {
                pattern.append(limit < 0 ? "-∞" : "∞").append('<');
            }
            else {
                double below = previousDouble(limit);
                if (Math.abs(limit - Math.rint(limit)) < Math.abs(below - Math.rint(below))) {
                    pattern.append(Double.toString(limit)).append('#');
                }
                else {
                    pattern.append(Double.toString(below)).append('<');
                }
            }
            String text = choiceFormats[i];
            boolean quote = text.indexOf('#') >= 0 || text.indexOf('<') >= 0 || text.indexOf('|') >= 0
                    || text.indexOf('≤') >= 0;
            if (quote) {
                pattern.append('\'');
            }
            for (int k = 0; k < text.length(); k++) {
                char c = text.charAt(k);
                pattern.append(c);
                if (c == '\'') {
                    pattern.append('\'');
                }
            }
            if (quote) {
                pattern.append('\'');
            }
        }
        return pattern.toString();
    }

    public void setChoices(double[] limits, String[] formats) {
        if (limits == null) {
            throw new NullPointerException("Cannot read the array length because \"limits\" is null");
        }
        if (formats == null) {
            throw new NullPointerException("Cannot read the array length because \"formats\" is null");
        }
        if (limits.length != formats.length) {
            throw new IllegalArgumentException("Input arrays must be of the same length.");
        }
        this.choiceLimits = Arrays.copyOf(limits, limits.length);
        this.choiceFormats = Arrays.copyOf(formats, formats.length);
    }

    public double[] getLimits() {
        return Arrays.copyOf(choiceLimits, choiceLimits.length);
    }

    public Object[] getFormats() {
        Object[] formats = new Object[choiceFormats.length];
        System.arraycopy(choiceFormats, 0, formats, 0, formats.length);
        return formats;
    }

    public StringBuffer format(long number, StringBuffer toAppendTo, FieldPosition status) {
        return format((double) number, toAppendTo, status);
    }

    /** The text of the last limit the number is at or above, the first text below them all. */
    public StringBuffer format(double number, StringBuffer toAppendTo, FieldPosition status) {
        int i = 0;
        while (i < choiceLimits.length && number >= choiceLimits[i]) {
            i++;
        }
        return toAppendTo.append(choiceFormats[i == 0 ? 0 : i - 1]);
    }

    /** The limit of the longest text found at the position, the first of equal ones; NaN where none is. */
    public Number parse(String text, ParsePosition status) {
        int start = status.getIndex();
        int best = -1;
        int length = -1;
        for (int i = 0; i < choiceFormats.length; i++) {
            String format = choiceFormats[i];
            if (format.length() > length && text.startsWith(format, start)) {
                best = i;
                length = format.length();
            }
        }
        if (best < 0) {
            status.setErrorIndex(start);
            return Double.valueOf(Double.NaN);
        }
        status.setIndex(start + length);
        return Double.valueOf(choiceLimits[best]);
    }

    public boolean isStrict() {
        throw new UnsupportedOperationException("ChoiceFormat does not utilize leniency when parsing");
    }

    public void setStrict(boolean strict) {
        throw new UnsupportedOperationException("ChoiceFormat does not utilize leniency when parsing");
    }

    public static final double nextDouble(double d) {
        return Math.nextUp(d);
    }

    public static double nextDouble(double d, boolean positive) {
        return positive ? Math.nextUp(d) : Math.nextDown(d);
    }

    public static final double previousDouble(double d) {
        return Math.nextDown(d);
    }

    public Object clone() {
        ChoiceFormat copy = (ChoiceFormat) super.clone();
        copy.choiceLimits = Arrays.copyOf(choiceLimits, choiceLimits.length);
        copy.choiceFormats = Arrays.copyOf(choiceFormats, choiceFormats.length);
        return copy;
    }

    @Cold
    public int hashCode() {
        int hash = choiceLimits.length;
        if (choiceFormats.length > 0) {
            hash ^= choiceFormats[choiceFormats.length - 1].hashCode();
        }
        return hash;
    }

    @Cold
    public boolean equals(Object obj) {
        if (obj == null) {
            return false;
        }
        if (this == obj) {
            return true;
        }
        if (getClass() != obj.getClass()) {
            return false;
        }
        ChoiceFormat other = (ChoiceFormat) obj;
        return Arrays.equals(choiceLimits, other.choiceLimits) && Arrays.equals(choiceFormats, other.choiceFormats);
    }

    /** The class and the pattern; a line break after it. */
    public String toString() {
        return "ChoiceFormat [pattern: \"" + toPattern() + "\"]\n";
    }
}
