public class R10 { static abstract class B { abstract void m(); } static class O extends B { void m() { } class N { Runnable f() { return O.super::m; } } } public static void main(String[] a) { } }
