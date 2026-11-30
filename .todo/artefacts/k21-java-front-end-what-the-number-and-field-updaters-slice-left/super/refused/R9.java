public class R9 { interface I { void m(); } static class O implements I { public void m() { } Runnable f() { return I.super::m; } } public static void main(String[] a) { } }
