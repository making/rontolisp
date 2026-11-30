public class C8 { interface I { default void m() { } } interface J extends I { } static class O implements J { void f() { I.super.m(); } } public static void main(String[] a) { } }
