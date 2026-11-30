public class R6 { static class B { void m() { } } static class O extends B { static Runnable f() { return O.super::m; } } public static void main(String[] a) { } }
