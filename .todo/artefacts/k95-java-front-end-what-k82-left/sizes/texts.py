# texts.py DIR: programs calling one member of String that takes a text at one site and at four, with a
# text that can be null and with a literal, written to DIR (SzContains1 .. SzSb4, SzNone calling none):
# what a member's refusal of a null costs a small program.
import sys
D=sys.argv[1]+'/'
head='''public class %s {
    static String a(String s, String t) {
%s
    }

    public static void main(String[] args) {
        String s = args.length > 5 ? "x" : "hello world";
        String t = args.length > 5 ? "y" : "o w";
        System.out.println(a(s, t));
    }
}
'''
def gen(name, exprs):
    body='        return "" + ' + ' + '.join(exprs) + ';'
    open(D+name+'.java','w').write(head%(name,body))
kinds={
 'Contains':'s.contains(t)', 'ContainsLit':'s.contains("lo")',
 'IndexOf':'s.indexOf(t)', 'IndexOfLit':'s.indexOf("lo")',
 'Sb':'new StringBuilder(t).length()', 'SbLit':'new StringBuilder("lo").length()',
 'Replace':'s.replace(t, t)', 'ReplaceLit':'s.replace("l", "L")',
 'StartsWith':'s.startsWith(t)', 'Join':'String.join(t, s, s)', 'JoinLit':'String.join(",", s, s)',
 'LastIndexOf':'s.lastIndexOf(t)', 'Copy':'new String(t)',
}
for k,e in kinds.items():
    for n in (1,4):
        gen('Sz%s%d'%(k,n), [e for i in range(n)])
gen('SzNone', ['s.length()'])
