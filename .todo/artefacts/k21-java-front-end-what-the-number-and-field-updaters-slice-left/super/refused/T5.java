public class T5 { static class B { int x; B(int x) { } } static class O extends B { O() { super(B.this.x); } } public static void main(String[] a) { } }
