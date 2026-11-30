public class R3 { interface I { int X = 1; } static class O implements I { int f() { return I.super.X; } } public static void main(String[] a) { } }
