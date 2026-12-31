// Third-party: the names and signatures of this class are those of the class of the same
// name in AssertJ 3.27 (Apache-2.0), Copyright 2012-2025 the original author or authors.
// Changed: a part of the members, their bodies written for rontolisp's experimental Java
// subset. Notice: THIRD-PARTY-NOTICES.txt, "AssertJ".
package org.assertj.core.api;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.stream.Stream;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import rontolisp.internal.Soft;

// Where a soft assertion starts: the assertion Assertions makes of the value, its
// failures collected by this provider.
public interface Java6BDDSoftAssertionsProvider extends SoftAssertionsProvider {

    default BooleanAssert then(boolean actual) {
        return Soft.soft(new BooleanAssert(actual), this);
    }

    default BooleanAssert then(Boolean actual) {
        return Soft.soft(new BooleanAssert(actual), this);
    }

    default CharacterAssert then(char actual) {
        return Soft.soft(new CharacterAssert(actual), this);
    }

    default CharacterAssert then(Character actual) {
        return Soft.soft(new CharacterAssert(actual), this);
    }

    default ByteArrayAssert then(byte[] actual) {
        return Soft.soft(new ByteArrayAssert(actual), this);
    }

    default CharArrayAssert then(char[] actual) {
        return Soft.soft(new CharArrayAssert(actual), this);
    }

    default ClassAssert then(Class<?> actual) {
        return Soft.soft(new ClassAssert(actual), this);
    }

    default <T extends Comparable<? super T>> AbstractComparableAssert<?, T> then(T actual) {
        return Soft.soft(new GenericComparableAssert<>(actual), this);
    }

    default <T> IterableAssert<T> then(Iterable<? extends T> actual) {
        return Soft.soft(new IterableAssert<>(actual), this);
    }

    default DoubleAssert then(double actual) {
        return Soft.soft(new DoubleAssert(actual), this);
    }

    default DoubleAssert then(Double actual) {
        return Soft.soft(new DoubleAssert(actual), this);
    }

    default DoubleArrayAssert then(double[] actual) {
        return Soft.soft(new DoubleArrayAssert(actual), this);
    }

    default FileAssert then(File actual) {
        return Soft.soft(new FileAssert(actual), this);
    }

    default <RESULT> FutureAssert<RESULT> then(Future<RESULT> actual) {
        return Soft.soft(new FutureAssert<>(actual), this);
    }

    default FloatAssert then(float actual) {
        return Soft.soft(new FloatAssert(actual), this);
    }

    default FloatAssert then(Float actual) {
        return Soft.soft(new FloatAssert(actual), this);
    }

    default IntegerAssert then(int actual) {
        return Soft.soft(new IntegerAssert(actual), this);
    }

    default IntArrayAssert then(int[] actual) {
        return Soft.soft(new IntArrayAssert(actual), this);
    }

    default IntegerAssert then(Integer actual) {
        return Soft.soft(new IntegerAssert(actual), this);
    }

    default <T> ListAssert<T> then(List<? extends T> actual) {
        return Soft.soft(new ListAssert<>(actual), this);
    }

    default <T> ListAssert<T> then(Stream<? extends T> actual) {
        return Soft.soft(new ListAssert<>(actual == null ? null : actual.toList()), this);
    }

    default LongAssert then(long actual) {
        return Soft.soft(new LongAssert(actual), this);
    }

    default LongAssert then(Long actual) {
        return Soft.soft(new LongAssert(actual), this);
    }

    default LongArrayAssert then(long[] actual) {
        return Soft.soft(new LongArrayAssert(actual), this);
    }

    default <T> ObjectAssert<T> then(T actual) {
        return Soft.soft(new ObjectAssert<>(actual), this);
    }

    default <T> ObjectArrayAssert<T> then(T[] actual) {
        return Soft.soft(new ObjectArrayAssert<>(actual), this);
    }

    default <K, V> MapAssert<K, V> then(Map<K, V> actual) {
        return Soft.soft(new MapAssert<>(actual), this);
    }

    default StringAssert then(String actual) {
        return Soft.soft(new StringAssert(actual), this);
    }

    default CharSequenceAssert then(CharSequence actual) {
        return Soft.soft(new CharSequenceAssert(actual), this);
    }

    default <T extends Throwable> ThrowableAssert<T> then(T actual) {
        return Soft.soft(new ThrowableAssert<>(actual), this);
    }

    // ---- what a piece of code throws: one that throws nothing is a failure collected,
    // and the checks that follow are of no throwable

    default AbstractThrowableAssert<?, ? extends Throwable> thenThrownBy(ThrowingCallable shouldRaiseThrowable) {
        return then(ThrowableAssert.catchThrowable(shouldRaiseThrowable)).hasBeenThrown();
    }

    default AbstractThrowableAssert<?, ? extends Throwable> thenThrownBy(ThrowingCallable shouldRaiseThrowable,
            String description, Object... args) {
        return then(ThrowableAssert.catchThrowable(shouldRaiseThrowable)).as(description, args).hasBeenThrown();
    }

    default AbstractThrowableAssert<?, ? extends Throwable> thenCode(ThrowingCallable shouldRaiseOrNotThrowable) {
        return then(ThrowableAssert.catchThrowable(shouldRaiseOrNotThrowable));
    }

    default <T> ObjectAssert<T> thenObject(T actual) {
        return Soft.soft(new ObjectAssert<>(actual), this);
    }

    default <T extends Throwable> ThrowableTypeAssert<T> thenExceptionOfType(Class<T> throwableType) {
        return new SoftThrowableTypeAssert<>(throwableType, this);
    }

    default ThrowableTypeAssert<RuntimeException> thenRuntimeException() {
        return thenExceptionOfType(RuntimeException.class);
    }

    default ThrowableTypeAssert<NullPointerException> thenNullPointerException() {
        return thenExceptionOfType(NullPointerException.class);
    }

    default ThrowableTypeAssert<IllegalArgumentException> thenIllegalArgumentException() {
        return thenExceptionOfType(IllegalArgumentException.class);
    }

    default ThrowableTypeAssert<IOException> thenIOException() {
        return thenExceptionOfType(IOException.class);
    }

    default ThrowableTypeAssert<IllegalStateException> thenIllegalStateException() {
        return thenExceptionOfType(IllegalStateException.class);
    }

    default ThrowableTypeAssert<Exception> thenException() {
        return thenExceptionOfType(Exception.class);
    }

    default ThrowableTypeAssert<ReflectiveOperationException> thenReflectiveOperationException() {
        return thenExceptionOfType(ReflectiveOperationException.class);
    }

    default ThrowableTypeAssert<IndexOutOfBoundsException> thenIndexOutOfBoundsException() {
        return thenExceptionOfType(IndexOutOfBoundsException.class);
    }
}
