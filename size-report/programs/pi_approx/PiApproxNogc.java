// pi_approx -- the Java edition for --no-gc: the same Leibniz loop as a reactor.
// println instead of printf (outside the subset), so it prints the shortest
// round-trip decimal, not 15 fixed decimals -- as pi_approx-nogc.lisp does.
//
// Run:
//   rontolisp size-report/programs/pi_approx/PiApproxNogc.java \
//     -o pi-nogc.wasm --no-gc --optimize=size
//   wasmtime run --invoke approxPi pi-nogc.wasm

public class PiApproxNogc {

    public static void approxPi() {
        double sum = 0.0;
        double sign = 1.0;
        for (int i = 0; i < 1_000_000; i++) {
            sum += sign / (2.0 * i + 1.0);
            sign = -sign;
        }
        System.out.println(sum * 4.0);
    }
}
