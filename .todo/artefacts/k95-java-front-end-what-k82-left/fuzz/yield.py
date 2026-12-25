# yield.py WORK: each form as the last statement of a switch expression's block, whether javac takes it and what it answers
import subprocess, os, sys
D=sys.argv[1]; os.makedirs(D+'/src',exist_ok=True); os.makedirs(D+'/cls',exist_ok=True)
forms=['yield (x);','yield (x) + 1;','yield (int) 3L;','yield (byte) x;','yield (x + 1) * 2;','yield -x;','yield +x;','yield ++x;','yield --x;','yield x++;','yield !z ? 1 : 2;','yield ~x;',
'yield (x);;','yield (z ? 1 : 2);','yield (a) -> a + 1;','yield (a, b) -> a + b;','yield (int a) -> a;','yield () -> 5;','yield a -> a;','yield (x = 4);','yield (Integer) x;','yield (switch (x) { case 1 -> 2; default -> 3; });',
'yield (switch (x) { case 1 -> 2; default -> { yield 7; } });','yield switch (x) { default -> { yield (x); } };','yield ("a").length();','yield (s).length();','yield (s.length());','yield (f(1, 2));','yield (f(1, 2)) + 1;','yield (f(1, 2), 3);','yield f(1, 2);','yield new int[] {1}[0];','yield (arr)[0];','yield (arr[0]);',
'yield (new Object() { int q() { return 1; } }).q();','yield (new Object() { int q() { ; return 1; } }.q());','yield (int) (x);','yield (s + ";").length();','yield (s == null) ? 1 : 2;','yield ((x));','yield (((x)) + (1));','yield (x)++;','yield (x)--;','yield (x).y;','yield "s".length();',"yield 'c';",'yield 1;','yield 0x1;','yield 1.5;','yield null;','yield this.w;','yield true;', 'yield (x) ; ;','yield (IntUnaryOperator & java.io.Serializable) a -> a;','yield (IntUnaryOperator) a -> a;','yield (IntUnaryOperator) (a) -> a;','yield (x > 1);','yield (x)instanceof Object;','yield (Object) s instanceof String;','yield (x) == 1;','yield (x) << 1;','yield (x) & 1;','yield (List<String>) o;','yield (int[]) o;','yield (String s2) -> 1;','yield ++x + 1;','yield ++arr[0];','yield --arr[0];','yield - -x;','yield ++(x);','yield int.class;','yield (() -> 1);', 'yield (IntSupplier) () -> 1;', 'yield (a) -> { return a; };','yield (x) -> { ; };']
fields='int w = 9; static int f(int a, int b) { return a * 10 + b; }'
i=0
for form in forms:
    n='Y%d'%i; i+=1
    src='''import java.util.*; import java.util.function.*;
public class %s { %s
  Object g(int k) { int x = 5; boolean z = false; String s = "str"; int[] arr = {6, 7}; Object o = List.of("l");
    OBJ r = switch (k) { case 0 -> 1; default -> { %s } }; return r; }
  public static void main(String[] args) { Object o = new %s().g(1); System.out.println(o instanceof Integer || o instanceof Boolean || o instanceof Character || o instanceof Double ? o : o == null ? "null" : "an object"); } }
''' % (n, fields, form, n)
    ok=None
    for t in ('Object','IntUnaryOperator','IntBinaryOperator','IntSupplier','ToIntFunction<String>','IntConsumer'):
        s2=src.replace('OBJ',t)
        if t!='Object': s2=s2.replace('case 0 -> 1;','case 0 -> null;')
        p='%s/src/%s.java'%(D,n); open(p,'w').write(s2)
        r=subprocess.run(['javac','-Xlint:none','-d',D+'/cls',p],capture_output=True,text=True)
        if r.returncode==0: ok=t; break
        if t=='Object': first=r.stderr.split('\n')[0].split('error: ')[-1]
    if ok:
        a=subprocess.run(['java','-cp',D+'/cls',n],capture_output=True,text=True)
        print('%-62s %s%s'%(form,(a.stdout+a.stderr).strip().split('\n')[0],'' if ok=='Object' else ' ('+ok+')'),flush=True)
    else: print('%-62s REFUSED %s'%(form,first),flush=True)
