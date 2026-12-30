// pi_approx -- the Java edition: Leibniz formula (pi/4 = 1 - 1/3 + 1/5 - ...),
// 1M iterations, the sum written to 15 decimal places.
//
// Run:
//   rontolisp size-report/programs/pi_approx/PiApprox.java -o pi.wasm --optimize=size
//   wasmtime run pi.wasm
//   java size-report/programs/pi_approx/PiApprox.java    # the same line from a JDK

void main() {
    double sum = 0.0;
    double sign = 1.0;
    for (int i = 0; i < 1_000_000; i++) {
        sum += sign / (2.0 * i + 1.0);
        sign = -sign;
    }
    System.out.printf("pi = %.15f%n", sum * 4.0);
}
