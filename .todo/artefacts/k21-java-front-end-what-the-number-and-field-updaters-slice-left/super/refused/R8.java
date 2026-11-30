public class R8 { interface I { default void m() { } } interface J extends I { } static class O implements J { Runnable f() { return I.super::m; } } public static void main(String[] a) { } }
