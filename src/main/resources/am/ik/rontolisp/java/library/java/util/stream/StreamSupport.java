// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.stream;

import java.util.Objects;
import java.util.Spliterator;
import java.util.function.Supplier;
import rontolisp.internal.DoubleFlow;
import rontolisp.internal.Flow;
import rontolisp.internal.IntFlow;
import rontolisp.internal.LongFlow;
import rontolisp.internal.ObjectFlow;

public final class StreamSupport {

    private StreamSupport() {
    }

    public static <T> Stream<T> stream(Spliterator<T> spliterator, boolean parallel) {
        Objects.requireNonNull(spliterator);
        return ObjectFlow.split(() -> spliterator,
                Flow.marked() ? Flow.reported(spliterator) : spliterator.characteristics(), parallel);
    }

    public static <T> Stream<T> stream(Supplier<? extends Spliterator<T>> supplier, int characteristics,
            boolean parallel) {
        Objects.requireNonNull(supplier);
        return ObjectFlow.split(supplier, characteristics, parallel);
    }

    public static IntStream intStream(Spliterator.OfInt spliterator, boolean parallel) {
        Objects.requireNonNull(spliterator);
        return IntFlow.split(() -> spliterator,
                Flow.marked() ? Flow.reported(spliterator) : spliterator.characteristics(), parallel);
    }

    public static IntStream intStream(Supplier<? extends Spliterator.OfInt> supplier, int characteristics,
            boolean parallel) {
        Objects.requireNonNull(supplier);
        return IntFlow.split(supplier, characteristics, parallel);
    }

    public static LongStream longStream(Spliterator.OfLong spliterator, boolean parallel) {
        Objects.requireNonNull(spliterator);
        return LongFlow.split(() -> spliterator,
                Flow.marked() ? Flow.reported(spliterator) : spliterator.characteristics(), parallel);
    }

    public static LongStream longStream(Supplier<? extends Spliterator.OfLong> supplier, int characteristics,
            boolean parallel) {
        Objects.requireNonNull(supplier);
        return LongFlow.split(supplier, characteristics, parallel);
    }

    public static DoubleStream doubleStream(Spliterator.OfDouble spliterator, boolean parallel) {
        Objects.requireNonNull(spliterator);
        return DoubleFlow.split(() -> spliterator,
                Flow.marked() ? Flow.reported(spliterator) : spliterator.characteristics(), parallel);
    }

    public static DoubleStream doubleStream(Supplier<? extends Spliterator.OfDouble> supplier, int characteristics,
            boolean parallel) {
        Objects.requireNonNull(supplier);
        return DoubleFlow.split(supplier, characteristics, parallel);
    }
}
