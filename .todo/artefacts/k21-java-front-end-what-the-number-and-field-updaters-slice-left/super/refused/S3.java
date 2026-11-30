public class S3 { interface I { default void m() { } } static class O implements I { static void f() { I.super.m(); } } public static void main(String[] a) { } }
