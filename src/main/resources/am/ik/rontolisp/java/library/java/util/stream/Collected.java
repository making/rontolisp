// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.stream;

import java.util.AbstractSet;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;

// A collector made of its four functions: what Collector.of and Collectors answer.
final class Collected<T, A, R> implements Collector<T, A, R> {

    private final Supplier<A> supplier;

    private final BiConsumer<A, T> accumulator;

    private final BinaryOperator<A> combiner;

    private final Function<A, R> finisher;

    static final int CONCURRENT = 1;

    static final int UNORDERED = 2;

    static final int IDENTITY = 4;

    // a bit for each mark, by its place in the enum
    private final int marks;

    Collected(Supplier<A> supplier, BiConsumer<A, T> accumulator, BinaryOperator<A> combiner,
            Function<A, R> finisher, int marks) {
        this.supplier = supplier;
        this.accumulator = accumulator;
        this.combiner = combiner;
        this.finisher = finisher;
        this.marks = marks;
    }

    // whether a collector can be of a class of the program's own, or be given a finisher
    // beside its marks: answered while the program is compiled, so any other has nothing
    // of what these need
    static native boolean own();

    // the marks of a collector: the set of them is asked only of a program's own class
    static int marks(Collector<?, ?, ?> collector) {
        return collector instanceof Collected<?, ?, ?> made ? made.marks : own() ? told(collector) : 0;
    }

    private static int told(Collector<?, ?, ?> collector) {
        Set<Characteristics> told = collector.characteristics();
        return (told.contains(Characteristics.CONCURRENT) ? CONCURRENT : 0)
                | (told.contains(Characteristics.UNORDERED) ? UNORDERED : 0)
                | (told.contains(Characteristics.IDENTITY_FINISH) ? IDENTITY : 0);
    }

    // a collector given a finisher and marks, of which IDENTITY_FINISH says that the
    // finisher is not applied
    static <T, A, R> Collector<T, A, R> given(Supplier<A> supplier, BiConsumer<A, T> accumulator,
            BinaryOperator<A> combiner, Function<A, R> finisher, Characteristics... marks) {
        return new Collected<T, A, R>(supplier, accumulator, combiner, finisher, marks(marks));
    }

    static int marks(Characteristics... given) {
        int marks = 0;
        for (Characteristics mark : given) {
            marks |= 1 << mark.ordinal();
        }
        return marks;
    }

    public Supplier<A> supplier() {
        return supplier;
    }

    public BiConsumer<A, T> accumulator() {
        return accumulator;
    }

    public BinaryOperator<A> combiner() {
        return combiner;
    }

    public Function<A, R> finisher() {
        return finisher;
    }

    // made when asked for
    public Set<Characteristics> characteristics() {
        return new Marks(marks);
    }

    // the marks as a set nothing changes, read in the order the enum declares them in
    private static final class Marks extends AbstractSet<Characteristics> implements Iterator<Characteristics> {

        // of the set all, of its iterator those still to come
        private int left;

        Marks(int marks) {
            left = marks;
        }

        public int size() {
            return Integer.bitCount(left);
        }

        public boolean contains(Object o) {
            return o instanceof Characteristics mark && (left & 1 << mark.ordinal()) != 0;
        }

        public Iterator<Characteristics> iterator() {
            return new Marks(left);
        }

        public boolean hasNext() {
            return left != 0;
        }

        public Characteristics next() {
            for (Characteristics mark : Characteristics.values()) {
                int bit = 1 << mark.ordinal();
                if ((left & bit) != 0) {
                    left -= bit;
                    return mark;
                }
            }
            throw new NoSuchElementException();
        }

        public void remove() {
            throw new UnsupportedOperationException();
        }
    }
}
