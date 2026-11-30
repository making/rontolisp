public class T6 { static class B { int x; B(int x) { } } static class O extends B { O() { super(B.super.x); } } public static void main(String[] a) { } }
