// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util;

import java.io.Serializable;
import java.util.function.IntFunction;
import java.util.function.IntToDoubleFunction;
import java.util.function.IntToLongFunction;
import java.util.function.IntUnaryOperator;
import java.util.stream.DoubleStream;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import rontolisp.internal.DoubleFlow;
import rontolisp.internal.IntFlow;
import rontolisp.internal.LongFlow;
import rontolisp.internal.ObjectFlow;
import rontolisp.internal.Sorting;

// The sorts of the numbers are forms over the host's sort; a sort of objects is a merge
// sort written here, stable as the specification asks.
public final class Arrays {

    private Arrays() {
    }

    // an array of the class of another
    static native <T> T[] newArray(T[] like, int length);

    private static void range(int length, int from, int to) {
        if (from > to) {
            throw new IllegalArgumentException("fromIndex(" + from + ") > toIndex(" + to + ")");
        }
        if (from < 0) {
            throw new ArrayIndexOutOfBoundsException("Array index out of range: " + from);
        }
        if (to > length) {
            throw new ArrayIndexOutOfBoundsException("Array index out of range: " + to);
        }
    }

    private static void slice(int length, int from, int to) {
        if (from > to) {
            throw new ArrayIndexOutOfBoundsException("origin(" + from + ") > fence(" + to + ")");
        }
        if (from < 0) {
            throw new ArrayIndexOutOfBoundsException("Array index out of range: " + from);
        }
        if (to > length) {
            throw new ArrayIndexOutOfBoundsException("Array index out of range: " + to);
        }
    }

    public static <T> Stream<T> stream(T[] array) {
        return ObjectFlow.of(array, 0, array.length);
    }

    public static <T> Stream<T> stream(T[] array, int from, int to) {
        slice(array.length, from, to);
        return ObjectFlow.of(array, from, to);
    }

    public static IntStream stream(int[] array) {
        return IntFlow.of(array, 0, array.length);
    }

    public static IntStream stream(int[] array, int from, int to) {
        slice(array.length, from, to);
        return IntFlow.of(array, from, to);
    }

    public static LongStream stream(long[] array) {
        return LongFlow.of(array, 0, array.length);
    }

    public static LongStream stream(long[] array, int from, int to) {
        slice(array.length, from, to);
        return LongFlow.of(array, from, to);
    }

    public static DoubleStream stream(double[] array) {
        return DoubleFlow.of(array, 0, array.length);
    }

    public static DoubleStream stream(double[] array, int from, int to) {
        slice(array.length, from, to);
        return DoubleFlow.of(array, from, to);
    }

    public static <T> Spliterator<T> spliterator(T[] array) {
        return spliterator(array, 0, array.length);
    }

    public static <T> Spliterator<T> spliterator(T[] array, int fromIndex, int toIndex) {
        return Spliterators.spliterator(array, fromIndex, toIndex,
                Spliterator.ORDERED | Spliterator.IMMUTABLE);
    }

    public static Spliterator.OfInt spliterator(int[] array) {
        return spliterator(array, 0, array.length);
    }

    public static Spliterator.OfInt spliterator(int[] array, int fromIndex, int toIndex) {
        return Spliterators.spliterator(array, fromIndex, toIndex, Spliterator.ORDERED | Spliterator.IMMUTABLE);
    }

    public static Spliterator.OfLong spliterator(long[] array) {
        return spliterator(array, 0, array.length);
    }

    public static Spliterator.OfLong spliterator(long[] array, int fromIndex, int toIndex) {
        return Spliterators.spliterator(array, fromIndex, toIndex, Spliterator.ORDERED | Spliterator.IMMUTABLE);
    }

    public static Spliterator.OfDouble spliterator(double[] array) {
        return spliterator(array, 0, array.length);
    }

    public static Spliterator.OfDouble spliterator(double[] array, int fromIndex, int toIndex) {
        return Spliterators.spliterator(array, fromIndex, toIndex, Spliterator.ORDERED | Spliterator.IMMUTABLE);
    }

    @SafeVarargs
    public static <T> List<T> asList(T... a) {
        return new ArrayList<>(a);
    }

    private static native void sortRange(int[] a, int from, int to);

    public static void sort(int[] a) {
        sortRange(a, 0, a.length);
    }

    public static void sort(int[] a, int from, int to) {
        range(a.length, from, to);
        sortRange(a, from, to);
    }

    private static native void sortRange(long[] a, int from, int to);

    public static void sort(long[] a) {
        sortRange(a, 0, a.length);
    }

    public static void sort(long[] a, int from, int to) {
        range(a.length, from, to);
        sortRange(a, from, to);
    }

    private static native void sortRange(double[] a, int from, int to);

    public static void sort(double[] a) {
        sortRange(a, 0, a.length);
    }

    public static void sort(double[] a, int from, int to) {
        range(a.length, from, to);
        sortRange(a, from, to);
    }

    private static native void sortRange(char[] a, int from, int to);

    public static void sort(char[] a) {
        sortRange(a, 0, a.length);
    }

    public static void sort(char[] a, int from, int to) {
        range(a.length, from, to);
        sortRange(a, from, to);
    }

    public static void sort(Object[] a) {
        sortObjects(a, 0, a.length, null);
    }

    public static void sort(Object[] a, int from, int to) {
        range(a.length, from, to);
        sortObjects(a, from, to, null);
    }

    public static <T> void sort(T[] a, Comparator<? super T> c) {
        sortObjects(a, 0, a.length, c);
    }

    public static <T> void sort(T[] a, int from, int to, Comparator<? super T> c) {
        range(a.length, from, to);
        sortObjects(a, from, to, c);
    }

    // A stable merge sort of a range: by the comparator, or by compareTo when it is null.
    // Fewer than 32 elements are sorted by the comparisons of the published list sort a JDK's
    // Arrays.sort names, the pairs a JDK asks about: the run the range starts with, one that
    // descends reversed, then each further element put after its equals by a binary search. A
    // program that can tell the pairs of more sorts by the whole of that sort.
    static void sortObjects(Object[] a, int from, int to, Comparator c) {
        if (asked()) {
            Sorting.sort(a, from, to, c);
            return;
        }
        if (to - from < 2) {
            return;
        }
        Object[] spare = new Object[to - from];
        merge(a, spare, from, to, c);
    }

    // Whether the program can tell which pairs its comparators are asked about: answered while
    // it is compiled.
    static native boolean asked();

    private static int order(Object x, Object y, Comparator c) {
        return c == null ? ((Comparable) x).compareTo(y) : c.compare(x, y);
    }

    private static void merge(Object[] a, Object[] spare, int from, int to, Comparator c) {
        int n = to - from;
        if (n < 32) {
            int end = from + 1;
            boolean down = order(a[end], a[from], c) < 0;
            while (++end < to && order(a[end], a[end - 1], c) < 0 == down) {
            }
            if (down) {
                for (int i = from, j = end; i < --j; i++) {
                    Object moved = a[i];
                    a[i] = a[j];
                    a[j] = moved;
                }
            }
            for (; end < to; end++) {
                Object moved = a[end];
                int left = from;
                int right = end;
                while (left < right) {
                    int middle = left + right >> 1;
                    if (order(moved, a[middle], c) < 0) {
                        right = middle;
                    }
                    else {
                        left = middle + 1;
                    }
                }
                for (int i = end; i > left; i--) {
                    a[i] = a[i - 1];
                }
                a[left] = moved;
            }
            return;
        }
        int middle = from + (n >> 1);
        merge(a, spare, from, middle, c);
        merge(a, spare, middle, to, c);
        if (order(a[middle - 1], a[middle], c) <= 0) {
            return;
        }
        System.arraycopy(a, from, spare, 0, middle - from);
        int left = 0;
        int leftEnd = middle - from;
        int right = middle;
        int out = from;
        while (left < leftEnd && right < to) {
            if (order(spare[left], a[right], c) <= 0) {
                a[out++] = spare[left++];
            }
            else {
                a[out++] = a[right++];
            }
        }
        while (left < leftEnd) {
            a[out++] = spare[left++];
        }
    }

    public static <T> T[] copyOf(T[] original, int length) {
        T[] copy = newArray(original, length);
        System.arraycopy(original, 0, copy, 0, original.length < length ? original.length : length);
        return copy;
    }

    public static <T> T[] copyOfRange(T[] original, int from, int to) {
        if (from > to) {
            throw new IllegalArgumentException(from + " > " + to);
        }
        T[] copy = newArray(original, to - from);
        int end = original.length < to ? original.length : to;
        System.arraycopy(original, from, copy, 0, end - from);
        return copy;
    }

    public static String toString(Object[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder text = new StringBuilder();
        text.append('[');
        for (int i = 0; i < a.length; i++) {
            if (i > 0) {
                text.append(", ");
            }
            text.append(a[i]);
        }
        return text.append(']').toString();
    }

    public static void fill(Object[] a, Object value) {
        for (int i = 0; i < a.length; i++) {
            a[i] = value;
        }
    }

    public static boolean equals(Object[] a, Object[] b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null || a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (!(a[i] == null ? b[i] == null : a[i].equals(b[i]))) {
                return false;
            }
        }
        return true;
    }

    public static int hashCode(Object[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; i++) {
            hash = 31 * hash + (a[i] == null ? 0 : a[i].hashCode());
        }
        return hash;
    }

    public static void fill(Object[] a, int from, int to, Object value) {
        range(a.length, from, to);
        for (int i = from; i < to; i++) {
            a[i] = value;
        }
    }

    // The index in a range of the element whose order to the key is 0, or -(where the key
    // would go) - 1.
    private static int search(int length, int from, int to, IntUnaryOperator order) {
        range(length, from, to);
        int low = from;
        int high = to - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            int found = order.applyAsInt(middle);
            if (found < 0) {
                low = middle + 1;
            }
            else if (found > 0) {
                high = middle - 1;
            }
            else {
                return middle;
            }
        }
        return -(low + 1);
    }

    public static int binarySearch(Object[] a, int from, int to, Object key) {
        return search(a.length, from, to, i -> ((Comparable) a[i]).compareTo(key));
    }

    public static <T> int binarySearch(T[] a, T key, Comparator<? super T> c) {
        return search(a.length, 0, a.length, i -> order(a[i], key, c));
    }

    public static <T> int binarySearch(T[] a, int from, int to, T key, Comparator<? super T> c) {
        return search(a.length, from, to, i -> order(a[i], key, c));
    }

    public static int binarySearch(int[] a, int from, int to, int key) {
        return search(a.length, from, to, i -> Integer.compare(a[i], key));
    }

    public static int binarySearch(long[] a, int from, int to, long key) {
        return search(a.length, from, to, i -> Long.compare(a[i], key));
    }

    public static int binarySearch(double[] a, int from, int to, double key) {
        return search(a.length, from, to, i -> Double.compare(a[i], key));
    }

    public static int binarySearch(char[] a, int from, int to, char key) {
        return search(a.length, from, to, i -> a[i] - key);
    }

    public static int binarySearch(Object[] a, Object key) {
        int low = 0;
        int high = a.length - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            int order = ((Comparable) a[middle]).compareTo(key);
            if (order < 0) {
                low = middle + 1;
            }
            else if (order > 0) {
                high = middle - 1;
            }
            else {
                return middle;
            }
        }
        return -(low + 1);
    }

    public static int[] copyOf(int[] original, int length) {
        int[] copy = new int[length];
        System.arraycopy(original, 0, copy, 0, original.length < length ? original.length : length);
        return copy;
    }

    public static int[] copyOfRange(int[] original, int from, int to) {
        if (from > to) {
            throw new IllegalArgumentException(from + " > " + to);
        }
        int[] copy = new int[to - from];
        int end = original.length < to ? original.length : to;
        System.arraycopy(original, from, copy, 0, end - from);
        return copy;
    }

    public static String toString(int[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder text = new StringBuilder();
        text.append('[');
        for (int i = 0; i < a.length; i++) {
            if (i > 0) {
                text.append(", ");
            }
            text.append(a[i]);
        }
        return text.append(']').toString();
    }

    public static void fill(int[] a, int value) {
        for (int i = 0; i < a.length; i++) {
            a[i] = value;
        }
    }

    public static void fill(int[] a, int from, int to, int value) {
        range(a.length, from, to);
        for (int i = from; i < to; i++) {
            a[i] = value;
        }
    }

    public static boolean equals(int[] a, int[] b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null || a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) {
                return false;
            }
        }
        return true;
    }

    public static int binarySearch(int[] a, int key) {
        int low = 0;
        int high = a.length - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            int order = a[middle] < key ? -1 : a[middle] > key ? 1 : 0;
            if (order < 0) {
                low = middle + 1;
            }
            else if (order > 0) {
                high = middle - 1;
            }
            else {
                return middle;
            }
        }
        return -(low + 1);
    }

    public static long[] copyOf(long[] original, int length) {
        long[] copy = new long[length];
        System.arraycopy(original, 0, copy, 0, original.length < length ? original.length : length);
        return copy;
    }

    public static long[] copyOfRange(long[] original, int from, int to) {
        if (from > to) {
            throw new IllegalArgumentException(from + " > " + to);
        }
        long[] copy = new long[to - from];
        int end = original.length < to ? original.length : to;
        System.arraycopy(original, from, copy, 0, end - from);
        return copy;
    }

    public static String toString(long[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder text = new StringBuilder();
        text.append('[');
        for (int i = 0; i < a.length; i++) {
            if (i > 0) {
                text.append(", ");
            }
            text.append(a[i]);
        }
        return text.append(']').toString();
    }

    public static void fill(long[] a, long value) {
        for (int i = 0; i < a.length; i++) {
            a[i] = value;
        }
    }

    public static void fill(long[] a, int from, int to, long value) {
        range(a.length, from, to);
        for (int i = from; i < to; i++) {
            a[i] = value;
        }
    }

    public static boolean equals(long[] a, long[] b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null || a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) {
                return false;
            }
        }
        return true;
    }

    public static int binarySearch(long[] a, long key) {
        int low = 0;
        int high = a.length - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            int order = a[middle] < key ? -1 : a[middle] > key ? 1 : 0;
            if (order < 0) {
                low = middle + 1;
            }
            else if (order > 0) {
                high = middle - 1;
            }
            else {
                return middle;
            }
        }
        return -(low + 1);
    }

    public static double[] copyOf(double[] original, int length) {
        double[] copy = new double[length];
        System.arraycopy(original, 0, copy, 0, original.length < length ? original.length : length);
        return copy;
    }

    public static double[] copyOfRange(double[] original, int from, int to) {
        if (from > to) {
            throw new IllegalArgumentException(from + " > " + to);
        }
        double[] copy = new double[to - from];
        int end = original.length < to ? original.length : to;
        System.arraycopy(original, from, copy, 0, end - from);
        return copy;
    }

    public static String toString(double[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder text = new StringBuilder();
        text.append('[');
        for (int i = 0; i < a.length; i++) {
            if (i > 0) {
                text.append(", ");
            }
            text.append(a[i]);
        }
        return text.append(']').toString();
    }

    public static void fill(double[] a, double value) {
        for (int i = 0; i < a.length; i++) {
            a[i] = value;
        }
    }

    public static void fill(double[] a, int from, int to, double value) {
        range(a.length, from, to);
        for (int i = from; i < to; i++) {
            a[i] = value;
        }
    }

    public static boolean equals(double[] a, double[] b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null || a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (Double.compare(a[i], b[i]) != 0) {
                return false;
            }
        }
        return true;
    }

    public static int binarySearch(double[] a, double key) {
        int low = 0;
        int high = a.length - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            int order = Double.compare(a[middle], key);
            if (order < 0) {
                low = middle + 1;
            }
            else if (order > 0) {
                high = middle - 1;
            }
            else {
                return middle;
            }
        }
        return -(low + 1);
    }

    public static char[] copyOf(char[] original, int length) {
        char[] copy = new char[length];
        System.arraycopy(original, 0, copy, 0, original.length < length ? original.length : length);
        return copy;
    }

    public static char[] copyOfRange(char[] original, int from, int to) {
        if (from > to) {
            throw new IllegalArgumentException(from + " > " + to);
        }
        char[] copy = new char[to - from];
        int end = original.length < to ? original.length : to;
        System.arraycopy(original, from, copy, 0, end - from);
        return copy;
    }

    public static String toString(char[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder text = new StringBuilder();
        text.append('[');
        for (int i = 0; i < a.length; i++) {
            if (i > 0) {
                text.append(", ");
            }
            text.append(a[i]);
        }
        return text.append(']').toString();
    }

    public static void fill(char[] a, char value) {
        for (int i = 0; i < a.length; i++) {
            a[i] = value;
        }
    }

    public static void fill(char[] a, int from, int to, char value) {
        range(a.length, from, to);
        for (int i = from; i < to; i++) {
            a[i] = value;
        }
    }

    public static boolean equals(char[] a, char[] b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null || a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) {
                return false;
            }
        }
        return true;
    }

    public static int binarySearch(char[] a, char key) {
        int low = 0;
        int high = a.length - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            int order = a[middle] < key ? -1 : a[middle] > key ? 1 : 0;
            if (order < 0) {
                low = middle + 1;
            }
            else if (order > 0) {
                high = middle - 1;
            }
            else {
                return middle;
            }
        }
        return -(low + 1);
    }

    public static boolean[] copyOf(boolean[] original, int length) {
        boolean[] copy = new boolean[length];
        System.arraycopy(original, 0, copy, 0, original.length < length ? original.length : length);
        return copy;
    }

    public static boolean[] copyOfRange(boolean[] original, int from, int to) {
        if (from > to) {
            throw new IllegalArgumentException(from + " > " + to);
        }
        boolean[] copy = new boolean[to - from];
        int end = original.length < to ? original.length : to;
        System.arraycopy(original, from, copy, 0, end - from);
        return copy;
    }

    public static String toString(boolean[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder text = new StringBuilder();
        text.append('[');
        for (int i = 0; i < a.length; i++) {
            if (i > 0) {
                text.append(", ");
            }
            text.append(a[i]);
        }
        return text.append(']').toString();
    }

    public static void fill(boolean[] a, boolean value) {
        for (int i = 0; i < a.length; i++) {
            a[i] = value;
        }
    }

    public static void fill(boolean[] a, int from, int to, boolean value) {
        range(a.length, from, to);
        for (int i = from; i < to; i++) {
            a[i] = value;
        }
    }

    public static boolean equals(boolean[] a, boolean[] b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null || a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) {
                return false;
            }
        }
        return true;
    }

    public static int hashCode(int[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; i++) {
            hash = 31 * hash + a[i];
        }
        return hash;
    }

    public static byte[] copyOf(byte[] original, int length) {
        byte[] copy = new byte[length];
        System.arraycopy(original, 0, copy, 0, original.length < length ? original.length : length);
        return copy;
    }

    public static byte[] copyOfRange(byte[] original, int from, int to) {
        if (from > to) {
            throw new IllegalArgumentException(from + " > " + to);
        }
        byte[] copy = new byte[to - from];
        int end = original.length < to ? original.length : to;
        System.arraycopy(original, from, copy, 0, end - from);
        return copy;
    }

    public static String toString(short[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder text = new StringBuilder();
        text.append('[');
        for (int i = 0; i < a.length; i++) {
            if (i > 0) {
                text.append(", ");
            }
            text.append(a[i]);
        }
        return text.append(']').toString();
    }

    public static String toString(float[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder text = new StringBuilder();
        text.append('[');
        for (int i = 0; i < a.length; i++) {
            if (i > 0) {
                text.append(", ");
            }
            text.append(a[i]);
        }
        return text.append(']').toString();
    }

    public static int hashCode(long[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; i++) {
            hash = 31 * hash + Long.hashCode(a[i]);
        }
        return hash;
    }

    public static int hashCode(double[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; i++) {
            hash = 31 * hash + Double.hashCode(a[i]);
        }
        return hash;
    }

    public static int hashCode(float[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; i++) {
            hash = 31 * hash + Float.hashCode(a[i]);
        }
        return hash;
    }

    public static int hashCode(char[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; i++) {
            hash = 31 * hash + a[i];
        }
        return hash;
    }

    public static int hashCode(short[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; i++) {
            hash = 31 * hash + a[i];
        }
        return hash;
    }

    public static int hashCode(boolean[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; i++) {
            hash = 31 * hash + (a[i] ? 1231 : 1237);
        }
        return hash;
    }

    public static boolean equals(short[] a, short[] b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null || a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) {
                return false;
            }
        }
        return true;
    }

    // Two floats are equal when their bits are: a NaN equals itself, the two zeros differ.
    public static boolean equals(float[] a, float[] b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null || a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (Float.floatToIntBits(a[i]) != Float.floatToIntBits(b[i])) {
                return false;
            }
        }
        return true;
    }

    public static void setAll(int[] a, IntUnaryOperator generator) {
        for (int i = 0; i < a.length; i++) {
            a[i] = generator.applyAsInt(i);
        }
    }

    public static void setAll(long[] a, IntToLongFunction generator) {
        for (int i = 0; i < a.length; i++) {
            a[i] = generator.applyAsLong(i);
        }
    }

    public static void setAll(double[] a, IntToDoubleFunction generator) {
        for (int i = 0; i < a.length; i++) {
            a[i] = generator.applyAsDouble(i);
        }
    }

    public static <T> void setAll(T[] a, IntFunction<? extends T> generator) {
        for (int i = 0; i < a.length; i++) {
            a[i] = generator.apply(i);
        }
    }

    // Two elements are deeply equal when both are arrays of one kind that are, or when
    // equals says so (Objects.deepEquals of two values too).
    static boolean deepEqual(Object x, Object y) {
        if (x instanceof Object[] a) {
            return y instanceof Object[] b && deepEquals(a, b);
        }
        if (x instanceof int[] a) {
            return y instanceof int[] b && equals(a, b);
        }
        if (x instanceof long[] a) {
            return y instanceof long[] b && equals(a, b);
        }
        if (x instanceof short[] a) {
            return y instanceof short[] b && equals(a, b);
        }
        if (x instanceof char[] a) {
            return y instanceof char[] b && equals(a, b);
        }
        if (x instanceof byte[] a) {
            return y instanceof byte[] b && equals(a, b);
        }
        if (x instanceof boolean[] a) {
            return y instanceof boolean[] b && equals(a, b);
        }
        if (x instanceof float[] a) {
            return y instanceof float[] b && equals(a, b);
        }
        if (x instanceof double[] a) {
            return y instanceof double[] b && equals(a, b);
        }
        return x == null ? y == null : x.equals(y);
    }

    public static boolean deepEquals(Object[] a, Object[] b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null || a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (!deepEqual(a[i], b[i])) {
                return false;
            }
        }
        return true;
    }

    public static int deepHashCode(Object[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; i++) {
            Object e = a[i];
            int element = 0;
            if (e instanceof Object[] v) {
                element = deepHashCode(v);
            } else if (e instanceof int[] v) {
                element = hashCode(v);
            } else if (e instanceof long[] v) {
                element = hashCode(v);
            } else if (e instanceof short[] v) {
                element = hashCode(v);
            } else if (e instanceof char[] v) {
                element = hashCode(v);
            } else if (e instanceof byte[] v) {
                element = hashCode(v);
            } else if (e instanceof boolean[] v) {
                element = hashCode(v);
            } else if (e instanceof float[] v) {
                element = hashCode(v);
            } else if (e instanceof double[] v) {
                element = hashCode(v);
            } else if (e != null) {
                element = e.hashCode();
            }
            hash = 31 * hash + element;
        }
        return hash;
    }

    public static String deepToString(Object[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder text = new StringBuilder();
        deepAppend(a, null, text);
        return text.toString();
    }

    // OPEN is the arrays being written around A, each {array, the one around it}: an
    // array met again inside itself is written [...]
    private static void deepAppend(Object[] a, Object[] open, StringBuilder text) {
        Object[] inside = {a, open};
        text.append('[');
        for (int i = 0; i < a.length; i++) {
            if (i > 0) {
                text.append(", ");
            }
            Object e = a[i];
            if (e instanceof Object[] nested) {
                boolean again = false;
                for (Object[] o = inside; o != null && !again; o = (Object[]) o[1]) {
                    again = o[0] == nested;
                }
                if (again) {
                    text.append("[...]");
                } else {
                    deepAppend(nested, inside, text);
                }
            } else if (e instanceof int[] v) {
                text.append(toString(v));
            } else if (e instanceof long[] v) {
                text.append(toString(v));
            } else if (e instanceof short[] v) {
                text.append(toString(v));
            } else if (e instanceof char[] v) {
                text.append(toString(v));
            } else if (e instanceof byte[] v) {
                text.append(toString(v));
            } else if (e instanceof boolean[] v) {
                text.append(toString(v));
            } else if (e instanceof float[] v) {
                text.append(toString(v));
            } else if (e instanceof double[] v) {
                text.append(toString(v));
            } else {
                text.append(e);
            }
        }
        text.append(']');
    }

    public static String toString(byte[] a) {
        if (a == null) {
            return "null";
        }
        StringBuilder text = new StringBuilder();
        text.append('[');
        for (int i = 0; i < a.length; i++) {
            if (i > 0) {
                text.append(", ");
            }
            text.append(a[i]);
        }
        return text.append(']').toString();
    }

    public static void fill(byte[] a, byte value) {
        for (int i = 0; i < a.length; i++) {
            a[i] = value;
        }
    }

    public static void fill(byte[] a, int from, int to, byte value) {
        range(a.length, from, to);
        for (int i = from; i < to; i++) {
            a[i] = value;
        }
    }

    public static boolean equals(byte[] a, byte[] b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null || a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) {
                return false;
            }
        }
        return true;
    }

    public static int hashCode(byte[] a) {
        if (a == null) {
            return 0;
        }
        int hash = 1;
        for (int i = 0; i < a.length; i++) {
            hash = 31 * hash + a[i];
        }
        return hash;
    }

    // The list Arrays.asList answers: the array itself, so of a fixed size.
    static final class ArrayList<E> extends AbstractList<E> implements RandomAccess, Serializable {

        private final E[] held;

        ArrayList(E[] held) {
            if (held == null) {
                throw new NullPointerException();
            }
            this.held = held;
        }

        public int size() {
            return held.length;
        }

        public E get(int index) {
            return held[index];
        }

        public E set(int index, E element) {
            E old = held[index];
            held[index] = element;
            return old;
        }

        public Object[] toArray() {
            Object[] out = new Object[held.length];
            System.arraycopy(held, 0, out, 0, held.length);
            return out;
        }

        public void sort(Comparator<? super E> c) {
            sortObjects(held, 0, held.length, c);
        }
    }
}
