public class C10 { static abstract class B { abstract void m(); } static class O extends B { void m() { } class N { void f() { O.super.m(); } } } public static void main(String[] a) { } }
