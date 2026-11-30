public class S8 { static class B { void m() { } } static class O extends B { static class N { void f() { O.super.m(); } } } public static void main(String[] a) { } }
