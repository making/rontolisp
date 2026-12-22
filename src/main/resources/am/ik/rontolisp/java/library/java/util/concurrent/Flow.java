// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util.concurrent;

public final class Flow {

    private Flow() {
    }

    // JDK 25 answers 256 (probed)
    public static int defaultBufferSize() {
        return 256;
    }

    @FunctionalInterface
    public static interface Publisher<T> {

        void subscribe(Subscriber<? super T> subscriber);
    }

    public static interface Subscriber<T> {

        void onSubscribe(Subscription subscription);

        void onNext(T item);

        void onError(Throwable throwable);

        void onComplete();
    }

    public static interface Subscription {

        void request(long n);

        void cancel();
    }

    public static interface Processor<T, R> extends Subscriber<T>, Publisher<R> {
    }
}
