public class R1 { static class B { int x; } static class O extends B { static int f() { return O.super.x; } } public static void main(String[] a) { } }
