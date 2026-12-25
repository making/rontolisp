# choice.py WORK: the type a JDK gives a switch expression standing alone (and a chain of conditionals) of narrow arms and int
# constants, and the rule of JavaLowering.promotedChoice beside it: the choices where the two differ
import subprocess, random, itertools, os, sys
D=sys.argv[1]; os.makedirs(D+'/cls',exist_ok=True)
R=random.Random(8)
A=['b','s','c','1','300','-1','i','CB','CC','CS','CB','CC','CS','BB','BC','BS','CI','CI',"'a'",'(byte) 5']
base=['b','s','c','1','300','-1','70000','i']
T=[list(t) for t in itertools.product(base,repeat=2)]+[list(t) for t in itertools.product(base,repeat=3)]
T+=[[R.choice(A) for _ in range(R.choice([2,3,3,4,5]))] for _ in range(1500)]
HEAD='''public class Choice%d {
    static final int CI = 7; static final byte CB = 5; static final char CC = 'x'; static final short CS = 6;
    static int i = 11; static char c = 'c'; static byte b = 12; static short s = 13;
    static Integer BI = 21; static Character BC = 'q'; static Byte BB = 23; static Short BS = 24;
    static String t(int x) { return "int"; } static String t(char x) { return "char"; } static String t(byte x) { return "byte"; } static String t(short x) { return "short"; } static String t(Object x) { return "Object"; }
'''
sw=lambda a: 'switch (k) { '+' '.join('case %d -> %s;'%(i,x) for i,x in enumerate(a[:-1]))+' default -> %s; }'%a[-1]
cd=lambda a: ' : '.join('k == %d ? %s'%(i,x) for i,x in enumerate(a[:-1]))+' : '+a[-1]
res=open(D+'/table.txt','w')
n=0
for q in range(0,len(T),320):
    part=T[q:q+320]; n+=1
    src=HEAD%n+'\n'.join('    static void m%d(int k) { var v = %s; var w = %s; System.out.println(t(v) + " " + t(w)); }'%(j,sw(a),cd(a)) for j,a in enumerate(part))+'\n    public static void main(String[] a) {\n'+'\n'.join('        m%d(0);'%j for j in range(len(part)))+'\n    }\n}\n'
    open('%s/Choice%d.java'%(D,n),'w').write(src)
    r=subprocess.run(['javac','-Xlint:none','-d',D+'/cls','%s/Choice%d.java'%(D,n)],capture_output=True,text=True)
    if r.returncode: print(r.stderr[:500]); break
    o=subprocess.run(['java','-cp',D+'/cls','Choice%d'%n],capture_output=True,text=True).stdout.split('\n')
    for a,l in zip(part,o): res.write(' '.join(a)+' -> '+l+'\n')
res.close()

def sp(a): return a.replace('(byte) 5','(byte)5').split()
TY={"'a'":'char','(byte)5':'byte','b':'byte','CB':'byte','BB':'byte','s':'short','CS':'short','BS':'short','c':'char','CC':'char','BC':'char'}
V={'1':1,'300':300,'-1':-1,'70000':70000,'CI':7}
CONST=('CB','CC','CS',"'a'",'(byte)5')
RNG={'byte':(-128,127),'short':(-32768,32767),'char':(0,65535)}
def rule(a):
    t=[TY.get(x,'int') for x in a]
    if len(set(t))==1: return 'Object' if len(set(a))==1 and a[0] in ('BB','BC','BS','BI') else t[0]
    narrow=set(t)-{'int'}
    if 'int' not in t: return 'int' if 'char' in narrow else 'short'
    if len(narrow)!=1: return 'int'
    n=narrow.pop(); one=t.count(n)==1
    return n if all((one or a[i] not in CONST) if t[i]==n else (a[i] in V and RNG[n][0]<=V[a[i]]<=RNG[n][1]) for i in range(len(a))) else 'int'
rows=[l.rstrip('\n').split(' -> ') for l in open(D+'/table.txt')]
bad=[(a,r,rule(sp(a))) for a,r in rows if rule(sp(a))!=r.split()[0]]
print(len(bad),'of',len(rows),'choices differ',bad[:20])
