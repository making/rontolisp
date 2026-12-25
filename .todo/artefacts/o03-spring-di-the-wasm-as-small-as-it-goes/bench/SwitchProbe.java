public class SwitchProbe {
          static int dense(byte[] code, int at) {
              int op = code[at] & 0xFF;
              int mixed = op + (op >> 1) + (op >> 2) + (op >> 3) + (op >> 4) + (op >> 5) + (op >> 6) + (op >> 7) + op * 3 + op % 7;
              switch (op) {
                  case 0: case 1: case 2: return mixed + 1000;
                  case 3: return mixed + 2000;
                  case 4: return mixed + 3000;
                  case 5: return mixed + 4000;
                  case 7: return mixed + 5000;
                  case 8: return mixed + 6000;
                  case 200: return mixed + 7000;
                  default: return -mixed;
              }
          }

          static String spread(int n) {
              int twice = n * 2;
              int mixed = twice ^ (twice >>> 3) ^ (twice << 1) ^ (twice + 1) ^ (twice - 1) ^ (twice / 3);
              switch (twice) {
                  case -2147483648: return "least" + mixed;
                  case -2000000: return "far below" + mixed;
                  case 0: return "zero" + mixed;
                  case 2000000: return "far above" + mixed;
                  case 2147483646: return "most" + mixed;
                  default: return (twice < 0 ? "below" : "above") + mixed;
              }
          }

          public static void main(String[] args) {
              byte[] code = {0, 2, 3, 6, 7, 8, 9, (byte) 200, (byte) 255, 127, (byte) 128};
              for (int at = 0; at < code.length; at++) System.out.print(dense(code, at) + (at < code.length - 1 ? " " : "\n"));
              System.out.println(spread(-1000000) + ", " + spread(0) + ", " + spread(1000000) + ", " + spread(1073741824) + ", " + spread(1073741823) + ", " + spread(5) + ", " + spread(-5));
          }
}
