# arms.py SEED PROGRAMS LINES OUT: switch expressions and conditionals of mixed arms, alone and in a context; what type and value each has
import random, sys
seed, programs, n, out = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
R = random.Random(seed)
PRIM = {'1':'int','70000':'int','-1':'int',"'a'":'char','(short) 3':'short','(byte) 2':'byte','CI':'int','CB':'byte','CC':'char','i':'int','c':'char','b':'byte','s':'short','5L':'long','l':'long','1.5f':'float','f':'float','2.5':'double','d':'double','true':'boolean','z':'boolean'}
REF = {'BI':'Integer','BL':'Long','BC':'Character','BB':'Byte','BS':'Short','BD':'Double','BF':'Float','BZ':'Boolean','"s"':'String','str':'String','null':'null','list':'List','NI':'Integer'}
ALL = list(PRIM) + list(REF)
RANK = {'byte':0,'short':1,'char':1,'int':2,'long':3,'float':4,'double':5}
UN = {'Integer':'int','Long':'long','Character':'char','Byte':'byte','Short':'short','Double':'double','Float':'float','Boolean':'boolean'}
CONST = {'1':1,'70000':70000,'-1':-1,'CI':7}
def ty(x): return PRIM.get(x) or REF[x]
def assignable(x, t):
    a = ty(x)
    if t == 'Object': return True
    if t in UN:  # a box
        if a == 'null': return x == 'null'
        if a == t: return True
        if a in UN: return False
        if a == UN[t]: return True
        return x in CONST and t in ('Byte','Short','Character') and rng(CONST[x], UN[t])
    if a == 'null' or a in ('String','List'): return False
    u = UN.get(a, a)
    if t == 'boolean' or u == 'boolean': return t == u
    if u == t: return True
    if RANK[u] < RANK[t] and not (t == 'char' or (u == 'char' and t == 'short') ) : return True
    return x in CONST and rng(CONST[x], t)
def rng(v, t): return {'byte':-128<=v<=127,'short':-32768<=v<=32767,'char':0<=v<=65535,'int':True,'long':True,'float':True,'double':True}.get(t,False)
def sw(a, how):
    if len(a) == 2 and how == 't': return '(k == 0 ? %s : %s)' % tuple(a)
    if len(a) == 3 and how == 't': return '(k == 0 ? %s : k == 1 ? %s : %s)' % tuple(a)
    r = ' '.join(('case %d -> %s;' % (i, x) if R.random() < .7 else 'case %d -> { yield %s; }' % (i, x)) for i, x in enumerate(a[:-1]))
    return '(switch (k) { %s default -> %s; })' % (r, a[-1])
def group():
    k = R.random()
    if k < .5: pool = [x for x in ALL if UN.get(ty(x), ty(x)) in RANK]
    elif k < .7: pool = ['1','-1','CI',"'a'",'(short) 3','(byte) 2','CB','CC','b','s','c','70000','BB','BC','BS']
    elif k < .8: pool = ['true','z','BZ']
    else: pool = ALL
    return [R.choice(pool) for _ in range(R.choice([2,3,3,4]))]
HEAD = '''import java.util.*;
public class %s {
    static final int CI = 7; static final byte CB = 5; static final char CC = 'x';
    static int i = 11; static char c = 'c'; static byte b = 12; static short s = 13; static long l = 14; static float f = 16777217f; static double d = 1e300; static boolean z = true;
    static Integer BI = 21, NI = null; static Long BL = 22L; static Character BC = 'q'; static Byte BB = 23; static Short BS = 24; static Double BD = 25.5; static Float BF = 26.5f; static Boolean BZ = false;
    static String str = "str"; static List<String> list = List.of("l", "m", "n");
    static String t(int x) { return "int " + x; } static String t(long x) { return "long " + x; } static String t(double x) { return "double " + x; } static String t(float x) { return "float " + x; } static String t(char x) { return "char " + (int) x; } static String t(byte x) { return "byte " + x; } static String t(short x) { return "short " + x; } static String t(boolean x) { return "boolean " + x; }
    static String t(Object x) { return "Object " + n(x); } static String t(String x) { return "String " + x; } static String t(Integer x) { return "Integer " + x; } static String t(Long x) { return "Long " + x; } static String t(Character x) { return "Character " + (x == null ? "null" : "" + (int) x); }
    static String n(Object x) { return x == null ? "null" : x.getClass().getSimpleName() + " " + (x instanceof Character q ? (int) q : x); }
    static String o(Object x) { return n(x); } static String wd(double x) { return "wd " + x; } static String wl(long x) { return "wl " + x; }
    static <T> T same(T x) { return x; }
    static String esc(String x) { StringBuilder r = new StringBuilder(); for (char q : x.toCharArray()) r.append(q < 32 || q > 126 ? "\\\\" + (int) q : "" + q); return r.toString(); }
    interface Q { String get(); }
    static void p(String name, Q q) { String r; try { r = q.get(); } catch (NullPointerException e) { r = "NPE"; } System.out.println(name + " " + esc(r)); }
'''
with open(out, 'w') as fo:
    for q in range(programs):
        name = 'Ar%d_%d' % (seed, q)
        body = []
        for j in range(n):
            a = group(); how = R.choice('sst')
            e = sw(a, how)
            allnull = all(ty(x) == 'null' for x in a)
            m = R.randrange(10)
            targets = [t for t in ('double','long','int','float','short','byte','char','Object','Integer','Long','Double','Character','Short','Byte','boolean','Boolean') if all(assignable(x, t) for x in a)]
            if m < 3 and not allnull: s = 'var v = %s; return t(v);' % e
            elif m < 5: s = 'return "" + %s;' % e
            elif m < 6: s = 'return o(%s);' % e
            elif m < 9 and targets:
                t = R.choice(targets); s = '%s v = %s; return n(v);' % (t, e)
            elif m == 9 and not allnull: s = 'return n(same(%s));' % e
            else: s = 'return o(%s);' % e
            body.append('        for (int j = 0; j < %d; j++) { final int k = j; p("%d", () -> { %s }); }' % (len(a), j, s))
        fo.write('//// %s\n%s%s    }\n}\n' % (name, HEAD % name, '    public static void main(String[] args) {\n' + '\n'.join(body) + '\n'))
