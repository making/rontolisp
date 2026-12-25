# each.py OUT N: one program a chunk of N templates of members_table.py, every template once with literals, to find what is refused
import sys
OUT, N = sys.argv[1], int(sys.argv[2])
sys.argv = ['members.py', '7', '0', '20', '/dev/null']
exec(open(__import__('os').path.join(__import__('os').path.dirname(__import__('os').path.abspath(__file__)), 'members.py')).read())
all = [(t, x) for t in SHOW for x in T[t]]
with open(OUT, 'w') as f:
    for c in range(0, len(all), N):
        name = 'Ea%d' % (c // N)
        s = HEAD % name + '    static void t0() {\n'
        for k, (t, text) in enumerate(all[c:c + N]):
            s += test(k, (t, text)) + '\n'
        f.write('//// ' + name + '\n' + s + '    }\n    public static void main(String[] args) { t0(); }\n}\n')
