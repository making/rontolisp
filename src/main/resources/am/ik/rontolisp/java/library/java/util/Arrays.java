// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util;

import java.io.Serializable;
import java.util.function.BinaryOperator;
import java.util.function.DoubleBinaryOperator;
import java.util.function.IntBinaryOperator;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.IntToDoubleFunction;
import java.util.function.IntToLongFunction;
import java.util.function.IntUnaryOperator;
import java.util.function.LongBinaryOperator;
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

    // ---- the members of the other primitive types, a sort of theirs by the int's or the double's

    public static void sort(byte[] a) {
        sort(a, 0, a.length);
    }

    public static void sort(byte[] a, int from, int to) {
        range(a.length, from, to);
        int[] wide = new int[to - from];
        for (int i = from; i < to; i++) {
            wide[i - from] = a[i];
        }
        sortRange(wide, 0, to - from);
        for (int i = from; i < to; i++) {
            a[i] = (byte) wide[i - from];
        }
    }

    public static void sort(short[] a) {
        sort(a, 0, a.length);
    }

    public static void sort(short[] a, int from, int to) {
        range(a.length, from, to);
        int[] wide = new int[to - from];
        for (int i = from; i < to; i++) {
            wide[i - from] = a[i];
        }
        sortRange(wide, 0, to - from);
        for (int i = from; i < to; i++) {
            a[i] = (short) wide[i - from];
        }
    }

    public static void sort(float[] a) {
        sort(a, 0, a.length);
    }

    public static void sort(float[] a, int from, int to) {
        range(a.length, from, to);
        double[] wide = new double[to - from];
        for (int i = from; i < to; i++) {
            wide[i - from] = a[i];
        }
        sortRange(wide, 0, to - from);
        for (int i = from; i < to; i++) {
            a[i] = (float) wide[i - from];
        }
    }

    public static short[] copyOf(short[] original, int length) {
        short[] copy = new short[length];
        System.arraycopy(original, 0, copy, 0, original.length < length ? original.length : length);
        return copy;
    }

    public static short[] copyOfRange(short[] original, int from, int to) {
        if (from > to) {
            throw new IllegalArgumentException(from + " > " + to);
        }
        short[] copy = new short[to - from];
        int end = original.length < to ? original.length : to;
        System.arraycopy(original, from, copy, 0, end - from);
        return copy;
    }

    public static void fill(short[] a, short value) {
        for (int i = 0; i < a.length; i++) {
            a[i] = value;
        }
    }

    public static void fill(short[] a, int from, int to, short value) {
        range(a.length, from, to);
        for (int i = from; i < to; i++) {
            a[i] = value;
        }
    }

    public static float[] copyOf(float[] original, int length) {
        float[] copy = new float[length];
        System.arraycopy(original, 0, copy, 0, original.length < length ? original.length : length);
        return copy;
    }

    public static float[] copyOfRange(float[] original, int from, int to) {
        if (from > to) {
            throw new IllegalArgumentException(from + " > " + to);
        }
        float[] copy = new float[to - from];
        int end = original.length < to ? original.length : to;
        System.arraycopy(original, from, copy, 0, end - from);
        return copy;
    }

    public static void fill(float[] a, float value) {
        for (int i = 0; i < a.length; i++) {
            a[i] = value;
        }
    }

    public static void fill(float[] a, int from, int to, float value) {
        range(a.length, from, to);
        for (int i = from; i < to; i++) {
            a[i] = value;
        }
    }

    public static int binarySearch(byte[] a, byte key) {
        return search(a.length, 0, a.length, i -> a[i] - key);
    }

    public static int binarySearch(byte[] a, int from, int to, byte key) {
        return search(a.length, from, to, i -> a[i] - key);
    }

    public static int binarySearch(short[] a, short key) {
        return search(a.length, 0, a.length, i -> a[i] - key);
    }

    public static int binarySearch(short[] a, int from, int to, short key) {
        return search(a.length, from, to, i -> a[i] - key);
    }

    public static int binarySearch(float[] a, float key) {
        return search(a.length, 0, a.length, i -> Float.compare(a[i], key));
    }

    public static int binarySearch(float[] a, int from, int to, float key) {
        return search(a.length, from, to, i -> Float.compare(a[i], key));
    }

    // ---- two arrays or ranges of them side by side

    // The first index two ranges differ at, the length of the shorter where it is the start of
    // the other, -1 where they are the same.
    private static int differing(int n, int m, IntPredicate differs) {
        int least = n < m ? n : m;
        for (int i = 0; i < least; i++) {
            if (differs.test(i)) {
                return i;
            }
        }
        return n == m ? -1 : least;
    }

    // The first order of two elements that is not 0, else that of the two lengths.
    private static int compared(int n, int m, IntUnaryOperator order) {
        int least = n < m ? n : m;
        for (int i = 0; i < least; i++) {
            int found = order.applyAsInt(i);
            if (found != 0) {
                return found;
            }
        }
        return n - m;
    }

    // Two arrays one of which is null at least: null comes first.
    private static int nulls(Object a, Object b) {
        return a == b ? 0 : a == null ? -1 : 1;
    }

    public static int mismatch(int[] a, int[] b) {
        return mismatch(a, 0, a.length, b, 0, b.length);
    }

    public static int mismatch(int[] a, int aFromIndex, int aToIndex, int[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return differing(aToIndex - aFromIndex, bToIndex - bFromIndex, i -> a[aFromIndex + i] != b[bFromIndex + i]);
    }

    public static boolean equals(int[] a, int aFromIndex, int aToIndex, int[] b, int bFromIndex, int bToIndex) {
        return mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex) < 0;
    }

    public static int compare(int[] a, int[] b) {
        return a == null || b == null ? nulls(a, b) : compare(a, 0, a.length, b, 0, b.length);
    }

    public static int compare(int[] a, int aFromIndex, int aToIndex, int[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return compared(aToIndex - aFromIndex, bToIndex - bFromIndex,
                i -> Integer.compare(a[aFromIndex + i], b[bFromIndex + i]));
    }

    public static int compareUnsigned(int[] a, int[] b) {
        return a == null || b == null ? nulls(a, b) : compareUnsigned(a, 0, a.length, b, 0, b.length);
    }

    public static int compareUnsigned(int[] a, int aFromIndex, int aToIndex, int[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return compared(aToIndex - aFromIndex, bToIndex - bFromIndex,
                i -> Integer.compareUnsigned(a[aFromIndex + i], b[bFromIndex + i]));
    }

    public static int mismatch(long[] a, long[] b) {
        return mismatch(a, 0, a.length, b, 0, b.length);
    }

    public static int mismatch(long[] a, int aFromIndex, int aToIndex, long[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return differing(aToIndex - aFromIndex, bToIndex - bFromIndex, i -> a[aFromIndex + i] != b[bFromIndex + i]);
    }

    public static boolean equals(long[] a, int aFromIndex, int aToIndex, long[] b, int bFromIndex, int bToIndex) {
        return mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex) < 0;
    }

    public static int compare(long[] a, long[] b) {
        return a == null || b == null ? nulls(a, b) : compare(a, 0, a.length, b, 0, b.length);
    }

    public static int compare(long[] a, int aFromIndex, int aToIndex, long[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return compared(aToIndex - aFromIndex, bToIndex - bFromIndex,
                i -> Long.compare(a[aFromIndex + i], b[bFromIndex + i]));
    }

    public static int compareUnsigned(long[] a, long[] b) {
        return a == null || b == null ? nulls(a, b) : compareUnsigned(a, 0, a.length, b, 0, b.length);
    }

    public static int compareUnsigned(long[] a, int aFromIndex, int aToIndex, long[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return compared(aToIndex - aFromIndex, bToIndex - bFromIndex,
                i -> Long.compareUnsigned(a[aFromIndex + i], b[bFromIndex + i]));
    }

    public static int mismatch(double[] a, double[] b) {
        return mismatch(a, 0, a.length, b, 0, b.length);
    }

    public static int mismatch(double[] a, int aFromIndex, int aToIndex, double[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return differing(aToIndex - aFromIndex, bToIndex - bFromIndex, i -> Double.compare(a[aFromIndex + i], b[bFromIndex + i]) != 0);
    }

    public static boolean equals(double[] a, int aFromIndex, int aToIndex, double[] b, int bFromIndex, int bToIndex) {
        return mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex) < 0;
    }

    public static int compare(double[] a, double[] b) {
        return a == null || b == null ? nulls(a, b) : compare(a, 0, a.length, b, 0, b.length);
    }

    public static int compare(double[] a, int aFromIndex, int aToIndex, double[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return compared(aToIndex - aFromIndex, bToIndex - bFromIndex,
                i -> Double.compare(a[aFromIndex + i], b[bFromIndex + i]));
    }

    public static int mismatch(char[] a, char[] b) {
        return mismatch(a, 0, a.length, b, 0, b.length);
    }

    public static int mismatch(char[] a, int aFromIndex, int aToIndex, char[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return differing(aToIndex - aFromIndex, bToIndex - bFromIndex, i -> a[aFromIndex + i] != b[bFromIndex + i]);
    }

    public static boolean equals(char[] a, int aFromIndex, int aToIndex, char[] b, int bFromIndex, int bToIndex) {
        return mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex) < 0;
    }

    public static int compare(char[] a, char[] b) {
        return a == null || b == null ? nulls(a, b) : compare(a, 0, a.length, b, 0, b.length);
    }

    public static int compare(char[] a, int aFromIndex, int aToIndex, char[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return compared(aToIndex - aFromIndex, bToIndex - bFromIndex,
                i -> Character.compare(a[aFromIndex + i], b[bFromIndex + i]));
    }

    public static int mismatch(boolean[] a, boolean[] b) {
        return mismatch(a, 0, a.length, b, 0, b.length);
    }

    public static int mismatch(boolean[] a, int aFromIndex, int aToIndex, boolean[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return differing(aToIndex - aFromIndex, bToIndex - bFromIndex, i -> a[aFromIndex + i] != b[bFromIndex + i]);
    }

    public static boolean equals(boolean[] a, int aFromIndex, int aToIndex, boolean[] b, int bFromIndex, int bToIndex) {
        return mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex) < 0;
    }

    public static int compare(boolean[] a, boolean[] b) {
        return a == null || b == null ? nulls(a, b) : compare(a, 0, a.length, b, 0, b.length);
    }

    public static int compare(boolean[] a, int aFromIndex, int aToIndex, boolean[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return compared(aToIndex - aFromIndex, bToIndex - bFromIndex,
                i -> Boolean.compare(a[aFromIndex + i], b[bFromIndex + i]));
    }

    public static int mismatch(byte[] a, byte[] b) {
        return mismatch(a, 0, a.length, b, 0, b.length);
    }

    public static int mismatch(byte[] a, int aFromIndex, int aToIndex, byte[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return differing(aToIndex - aFromIndex, bToIndex - bFromIndex, i -> a[aFromIndex + i] != b[bFromIndex + i]);
    }

    public static boolean equals(byte[] a, int aFromIndex, int aToIndex, byte[] b, int bFromIndex, int bToIndex) {
        return mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex) < 0;
    }

    public static int compare(byte[] a, byte[] b) {
        return a == null || b == null ? nulls(a, b) : compare(a, 0, a.length, b, 0, b.length);
    }

    public static int compare(byte[] a, int aFromIndex, int aToIndex, byte[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return compared(aToIndex - aFromIndex, bToIndex - bFromIndex,
                i -> Byte.compare(a[aFromIndex + i], b[bFromIndex + i]));
    }

    public static int compareUnsigned(byte[] a, byte[] b) {
        return a == null || b == null ? nulls(a, b) : compareUnsigned(a, 0, a.length, b, 0, b.length);
    }

    public static int compareUnsigned(byte[] a, int aFromIndex, int aToIndex, byte[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return compared(aToIndex - aFromIndex, bToIndex - bFromIndex,
                i -> Byte.compareUnsigned(a[aFromIndex + i], b[bFromIndex + i]));
    }

    public static int mismatch(short[] a, short[] b) {
        return mismatch(a, 0, a.length, b, 0, b.length);
    }

    public static int mismatch(short[] a, int aFromIndex, int aToIndex, short[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return differing(aToIndex - aFromIndex, bToIndex - bFromIndex, i -> a[aFromIndex + i] != b[bFromIndex + i]);
    }

    public static boolean equals(short[] a, int aFromIndex, int aToIndex, short[] b, int bFromIndex, int bToIndex) {
        return mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex) < 0;
    }

    public static int compare(short[] a, short[] b) {
        return a == null || b == null ? nulls(a, b) : compare(a, 0, a.length, b, 0, b.length);
    }

    public static int compare(short[] a, int aFromIndex, int aToIndex, short[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return compared(aToIndex - aFromIndex, bToIndex - bFromIndex,
                i -> Short.compare(a[aFromIndex + i], b[bFromIndex + i]));
    }

    public static int compareUnsigned(short[] a, short[] b) {
        return a == null || b == null ? nulls(a, b) : compareUnsigned(a, 0, a.length, b, 0, b.length);
    }

    public static int compareUnsigned(short[] a, int aFromIndex, int aToIndex, short[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return compared(aToIndex - aFromIndex, bToIndex - bFromIndex,
                i -> Short.compareUnsigned(a[aFromIndex + i], b[bFromIndex + i]));
    }

    public static int mismatch(float[] a, float[] b) {
        return mismatch(a, 0, a.length, b, 0, b.length);
    }

    public static int mismatch(float[] a, int aFromIndex, int aToIndex, float[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return differing(aToIndex - aFromIndex, bToIndex - bFromIndex, i -> Float.compare(a[aFromIndex + i], b[bFromIndex + i]) != 0);
    }

    public static boolean equals(float[] a, int aFromIndex, int aToIndex, float[] b, int bFromIndex, int bToIndex) {
        return mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex) < 0;
    }

    public static int compare(float[] a, float[] b) {
        return a == null || b == null ? nulls(a, b) : compare(a, 0, a.length, b, 0, b.length);
    }

    public static int compare(float[] a, int aFromIndex, int aToIndex, float[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return compared(aToIndex - aFromIndex, bToIndex - bFromIndex,
                i -> Float.compare(a[aFromIndex + i], b[bFromIndex + i]));
    }

    public static int mismatch(Object[] a, Object[] b) {
        return mismatch(a, 0, a.length, b, 0, b.length);
    }

    public static int mismatch(Object[] a, int aFromIndex, int aToIndex, Object[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return differing(aToIndex - aFromIndex, bToIndex - bFromIndex,
                i -> !Objects.equals(a[aFromIndex + i], b[bFromIndex + i]));
    }

    public static boolean equals(Object[] a, int aFromIndex, int aToIndex, Object[] b, int bFromIndex, int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return aToIndex - aFromIndex == bToIndex - bFromIndex
                && mismatch(a, aFromIndex, aToIndex, b, bFromIndex, bToIndex) < 0;
    }

    public static <T extends Comparable<? super T>> int compare(T[] a, T[] b) {
        return a == null || b == null ? nulls(a, b) : compare(a, 0, a.length, b, 0, b.length);
    }

    public static <T extends Comparable<? super T>> int compare(T[] a, int aFromIndex, int aToIndex, T[] b, int bFromIndex,
            int bToIndex) {
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return compared(aToIndex - aFromIndex, bToIndex - bFromIndex, i -> {
            T x = a[aFromIndex + i];
            T y = b[bFromIndex + i];
            return x == null || y == null ? nulls(x, y) : x == y ? 0 : x.compareTo(y);
        });
    }

    // An element beside itself is not asked about, but by equals of two arrays.
    public static <T> int mismatch(T[] a, T[] b, Comparator<? super T> cmp) {
        given(cmp);
        return mismatch(a, 0, a.length, b, 0, b.length, cmp);
    }

    public static <T> int mismatch(T[] a, int aFromIndex, int aToIndex, T[] b, int bFromIndex, int bToIndex,
            Comparator<? super T> cmp) {
        given(cmp);
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return differing(aToIndex - aFromIndex, bToIndex - bFromIndex, i -> a[aFromIndex + i] != b[bFromIndex + i]
                && cmp.compare(a[aFromIndex + i], b[bFromIndex + i]) != 0);
    }

    public static <T> boolean equals(T[] a, T[] a2, Comparator<? super T> cmp) {
        given(cmp);
        return a == a2 || a != null && a2 != null && equals(a, 0, a.length, a2, 0, a2.length, cmp);
    }

    public static <T> boolean equals(T[] a, int aFromIndex, int aToIndex, T[] b, int bFromIndex, int bToIndex,
            Comparator<? super T> cmp) {
        given(cmp);
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        int n = aToIndex - aFromIndex;
        return n == bToIndex - bFromIndex
                && differing(n, n, i -> cmp.compare(a[aFromIndex + i], b[bFromIndex + i]) != 0) < 0;
    }

    public static <T> int compare(T[] a, T[] b, Comparator<? super T> cmp) {
        given(cmp);
        return a == null || b == null ? nulls(a, b) : compare(a, 0, a.length, b, 0, b.length, cmp);
    }

    public static <T> int compare(T[] a, int aFromIndex, int aToIndex, T[] b, int bFromIndex, int bToIndex,
            Comparator<? super T> cmp) {
        given(cmp);
        range(a.length, aFromIndex, aToIndex);
        range(b.length, bFromIndex, bToIndex);
        return compared(aToIndex - aFromIndex, bToIndex - bFromIndex, i -> a[aFromIndex + i] == b[bFromIndex + i] ? 0
                : cmp.compare(a[aFromIndex + i], b[bFromIndex + i]));
    }

    private static void given(Object function) {
        if (function == null) {
            throw new NullPointerException();
        }
    }

    // ---- the parallel members, each done by the one thread that asks

    public static void parallelSort(byte[] a) {
        sort(a);
    }

    public static void parallelSort(byte[] a, int from, int to) {
        sort(a, from, to);
    }

    public static void parallelSort(char[] a) {
        sort(a);
    }

    public static void parallelSort(char[] a, int from, int to) {
        sort(a, from, to);
    }

    public static void parallelSort(short[] a) {
        sort(a);
    }

    public static void parallelSort(short[] a, int from, int to) {
        sort(a, from, to);
    }

    public static void parallelSort(int[] a) {
        sort(a);
    }

    public static void parallelSort(int[] a, int from, int to) {
        sort(a, from, to);
    }

    public static void parallelSort(long[] a) {
        sort(a);
    }

    public static void parallelSort(long[] a, int from, int to) {
        sort(a, from, to);
    }

    public static void parallelSort(float[] a) {
        sort(a);
    }

    public static void parallelSort(float[] a, int from, int to) {
        sort(a, from, to);
    }

    public static void parallelSort(double[] a) {
        sort(a);
    }

    public static void parallelSort(double[] a, int from, int to) {
        sort(a, from, to);
    }

    public static <T extends Comparable<? super T>> void parallelSort(T[] a) {
        sort(a);
    }

    public static <T extends Comparable<? super T>> void parallelSort(T[] a, int from, int to) {
        sort(a, from, to);
    }

    public static <T> void parallelSort(T[] a, Comparator<? super T> cmp) {
        sort(a, cmp);
    }

    public static <T> void parallelSort(T[] a, int from, int to, Comparator<? super T> cmp) {
        sort(a, from, to, cmp);
    }

    public static void parallelSetAll(int[] array, IntUnaryOperator generator) {
        given(generator);
        setAll(array, generator);
    }

    public static void parallelSetAll(long[] array, IntToLongFunction generator) {
        given(generator);
        setAll(array, generator);
    }

    public static void parallelSetAll(double[] array, IntToDoubleFunction generator) {
        given(generator);
        setAll(array, generator);
    }

    public static <T> void parallelSetAll(T[] array, IntFunction<? extends T> generator) {
        given(generator);
        setAll(array, generator);
    }

    public static void parallelPrefix(int[] array, IntBinaryOperator op) {
        parallelPrefix(array, 0, array.length, op);
    }

    public static void parallelPrefix(int[] array, int fromIndex, int toIndex, IntBinaryOperator op) {
        given(op);
        range(array.length, fromIndex, toIndex);
        for (int i = fromIndex + 1; i < toIndex; i++) {
            array[i] = op.applyAsInt(array[i - 1], array[i]);
        }
    }

    public static void parallelPrefix(long[] array, LongBinaryOperator op) {
        parallelPrefix(array, 0, array.length, op);
    }

    public static void parallelPrefix(long[] array, int fromIndex, int toIndex, LongBinaryOperator op) {
        given(op);
        range(array.length, fromIndex, toIndex);
        for (int i = fromIndex + 1; i < toIndex; i++) {
            array[i] = op.applyAsLong(array[i - 1], array[i]);
        }
    }

    public static void parallelPrefix(double[] array, DoubleBinaryOperator op) {
        parallelPrefix(array, 0, array.length, op);
    }

    public static void parallelPrefix(double[] array, int fromIndex, int toIndex, DoubleBinaryOperator op) {
        given(op);
        range(array.length, fromIndex, toIndex);
        for (int i = fromIndex + 1; i < toIndex; i++) {
            array[i] = op.applyAsDouble(array[i - 1], array[i]);
        }
    }

    public static <T> void parallelPrefix(T[] array, BinaryOperator<T> op) {
        parallelPrefix(array, 0, array.length, op);
    }

    public static <T> void parallelPrefix(T[] array, int fromIndex, int toIndex, BinaryOperator<T> op) {
        given(op);
        range(array.length, fromIndex, toIndex);
        for (int i = fromIndex + 1; i < toIndex; i++) {
            array[i] = op.apply(array[i - 1], array[i]);
        }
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
