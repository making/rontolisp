# reflect.py SEED PROGRAMS TESTS OUT: annotations and reflection as programs use them -- annotations of the program's own on classes, fields, methods,
# parameters, constructors and record components, read back; members listed, looked up, called, read and written; proxies, enum constants, arrays, records
# taken apart and made; for Four.java (-Dtidy=true)
import random, sys
R = random.Random(0)
def pick(a): return R.choice(a)
def chance(p): return R.random() < p
ET = ['String', 'int', 'long', 'boolean', 'double', 'char', 'Class<?>', 'Level', 'String[]', 'int[]', 'Tag', 'Tag[]', 'Class<?>[]', 'byte', 'Level[]', 'float', 'short']
FT = ['int', 'String', 'long', 'double', 'boolean', 'Integer', 'List<String>', 'Map<String, Integer>', 'int[]', 'String[]', 'Level', 'Object', 'char', 'Optional<String>', 'byte', 'float', 'List<? extends Number>', 'Set<Level>']
VT = {'int': ['1', '-5', '42'], 'String': ['"a"', '"bb"', 'null'], 'long': ['7L', '1L << 40'], 'double': ['1.5', '2'], 'boolean': ['true', 'false'], 'Integer': ['3', 'null'], 'List<String>': ['List.of("x")', 'new ArrayList<>()'], 'Map<String, Integer>': ['Map.of("k", 1)'], 'int[]': ['{1, 2}', 'new int[3]'], 'String[]': ['{"p"}'], 'Level': ['Level.HIGH', 'Level.LOW'], 'Object': ['4', '"o"', 'null', "'c'"], 'char': ["'z'"], 'Optional<String>': ['Optional.of("q")'], 'byte': ['8'], 'float': ['0.5f'], 'List<? extends Number>': ['List.of(1, 2.5)'], 'Set<Level>': ['EnumSet.of(Level.LOW)']}
def el(t):
    b = lambda u: {'String': pick(['"v"', '""', '"a\\"b\\n"', '"é"', 'Konst.NAME', '"x" + 1']), 'int': pick(['1', '-2', '3 * 4', 'Integer.MAX_VALUE', 'Konst.N']), 'long': pick(['5', '5L', '-1L']), 'boolean': pick(['true', 'false', '1 > 0']), 'double': pick(['1.0', '0.5', '1e10', 'Double.NaN']), 'char': pick(["'c'", "'\\''", "'\\n'"]), 'Class<?>': pick(['String.class', 'int.class', 'int[].class', 'void.class', 'Level.class', 'Map.Entry.class', 'Object.class', 'C0.class']), 'Level': pick(['Level.LOW', 'Level.MID', 'Level.HIGH']), 'Tag': pick(['@Tag("t")', '@Tag(value = "u", n = 2)', '@Tag']), 'byte': pick(['1', '(byte) 0xff']), 'float': pick(['1f', '2.5f']), 'short': pick(['3', '-3'])}[u]
    if t.endswith('[]'):
        u = t[:-2]; n = pick([0, 1, 1, 2, 3])
        return b(u) if n == 1 and chance(0.5) else '{%s}' % ', '.join(b(u) for _ in range(n))
    return b(t)
class P:
    def __init__(self, n):
        self.n = n; self.an = []; self.cs = []; self.src = []
        for i in range(pick([2, 3, 4])):
            es = {('value' if j == 0 and chance(0.6) else 'e%d' % j): (pick(ET), chance(0.6)) for j in range(pick([0, 1, 2, 3, 4]))}
            tg = pick(['', '', '@Target({ElementType.TYPE, ElementType.METHOD, ElementType.FIELD, ElementType.PARAMETER, ElementType.CONSTRUCTOR, ElementType.RECORD_COMPONENT})', '@Target({ElementType.METHOD, ElementType.TYPE})'])
            inh = chance(0.3); rep = chance(0.25); ret = pick(['RUNTIME'] * 6 + ['CLASS'])
            self.an.append((i, es, tg, inh, rep, ret))
            if rep: self.src.append('    @Retention(RetentionPolicy.%s) %s %s@interface A%ds { A%d[] value(); }' % (ret, tg, '@Inherited ' if inh else '', i, i))
            self.src.append('    @Retention(RetentionPolicy.%s) %s %s%s@interface A%d { %s }' % (ret, tg, '@Inherited ' if inh else '', '@Repeatable(A%ds.class) ' % i if rep else '', i, ' '.join('%s %s()%s;' % (t, e, ' default ' + el(t) if d else '') for e, (t, d) in es.items())))
        for i in range(pick([3, 4, 5])): self.cs.append(self.klass(i))
    def use(self, where, p=0.45):
        o = []
        for i, es, tg, inh, rep, ret in self.an:
            if not chance(p) or 'RECORD' not in tg and tg and where not in ('m', 't'): continue
            for _ in range(pick([1, 1, 2]) if rep else 1):
                vs = ['%s = %s' % (e, el(t)) for e, (t, d) in es.items() if not d or chance(0.5)]
                if len(vs) == 1 and vs[0].startswith('value = ') and chance(0.7): vs = [vs[0][8:]]
                o.append('@A%d%s' % (i, '(%s)' % ', '.join(vs) if vs or chance(0.2) else ''))
        return ' '.join(o) + (' ' if o else '')
    def above(self, c):
        r = [k for k in [c['up']] + c['faces'] if k]
        return r + [x for k in r for x in self.above(k)]
    def klass(self, i):
        kind = pick(['class'] * 5 + ['record', 'interface', 'enum'])
        if i == 0: kind = 'class'
        fs, ms, cts = [], [], []
        up = pick([c for c in self.cs if c['kind'] == 'class'] or [None]) if chance(0.5) and kind == 'class' else None
        faces = [c for c in self.cs if c['kind'] == 'interface' and chance(0.6)]
        tv = '<T>' if kind == 'class' and chance(0.2) else '<T extends Comparable<T>>' if kind == 'class' and chance(0.1) else ''
        c = dict(i=i, kind=kind, fs=fs, ms=ms, cts=cts, up=up, faces=faces, tv=tv)
        o = []
        mod = pick(['', 'public ', 'private ', 'protected ', 'final ', 'abstract ', 'public final ']) if kind == 'class' and i else ''
        if up and 'final' in up['mod']: up = c['up'] = None
        c['mod'] = mod
        head = '    %s%s%s%s C%d%s' % (self.use('t', 0.5), mod, 'static ' if kind == 'class' else '', kind, i, tv)
        if kind == 'record':
            ts = [pick(FT[:13]) for _ in range(pick([1, 2, 3]))]
            head += '(%s)' % ', '.join('%s%s r%d' % (self.use('p', 0.3), t, j) for j, t in enumerate(ts))
            fs += [('private final ', t, 'r%d' % j) for j, t in enumerate(ts)]; cts.append(ts)
        if up: head += ' extends C%d%s' % (up['i'], '<String>' if up['tv'] else '')
        if faces and kind != 'interface': head += ' implements ' + ', '.join('C%d' % f['i'] for f in faces)
        elif faces: head += ' extends ' + ', '.join('C%d' % f['i'] for f in faces)
        o.append(head + ' {')
        if kind == 'enum': o.append('        %sX%s, Y, Z; ' % (self.use('p', 0.3), pick(['', ' { public String toString() { return "ex"; } }'])))
        if kind in ('class', 'enum'):
            for j in range(pick([0, 1, 2, 3, 4])):
                t = pick(FT + (['T', 'List<T>'] if tv else [])); m = pick(['', 'public ', 'private ', 'protected ', 'public static ', 'static final ', 'private final ', 'final ', 'volatile ', 'transient '])
                v = 'null' if 'T' in t and t in ('T', 'List<T>') else pick(VT[t])
                if 'static' in m and 'T' in t and t in ('T', 'List<T>'): m = ''
                fs.append((m, t, 'f%d' % j)); o.append('        %s%s%s f%d = %s;' % (self.use('p'), m, t, j, v))
        if kind == 'class':
            for ts in ([[]] if chance(0.7) or True else []) + ([[pick(FT[:13]) for _ in range(pick([1, 2]))]] if chance(0.6) else []):
                m = pick(['', 'public ', 'private ', 'protected ']) if ts else pick(['', 'public '])
                cts.append(ts); o.append('        %s%sC%d(%s)%s { %s}' % (self.use('p', 0.3), m, i, ', '.join('%s%s a%d' % (self.use('p', 0.2), t, j) for j, t in enumerate(ts)), pick(['', ' throws java.io.IOException']) if ts else '', 'G.log("new C%d%s"); ' % (i, len(ts) or '')))
        for j in range(pick([1, 2, 3, 4])):
            ts = [pick(FT[:13] + (['T'] if tv else [])) for _ in range(pick([0, 0, 1, 2]))]; r = pick(FT[:13] + ['void', 'void'])
            n = 'm%d' % pick([j, j, j, 0])
            if any(x[2] == n and len(x[3]) == len(ts) for x in ms) or any(x[2] == n and len(x[3]) == len(ts) for k in self.above(c) for x in k['ms']): continue
            m = pick(['public ', 'default ', 'static ', 'public ']) if kind == 'interface' else pick(['', 'public ', 'private ', 'protected ', 'public static ', 'static ', 'final ', 'synchronized ', 'public final '])
            if 'static' in m and 'T' in ts: ts = []
            tp = pick(['', '', '', '<U> ', '<U extends Number> ']); va = ts and ts[-1].endswith('[]') and chance(0.5)
            body = '{ G.log("C%d.%s" + %s); %s%s }' % (i, n, ' + "," + '.join('G.text(a%d)' % k for k in range(len(ts))) or '""', pick(['', '', 'if (%s) throw new IllegalStateException("bad %s"); ' % (pick(['a0 == null', 'G.LOG.length() > 20']) if ts and ts[0][0].isupper() else 'G.LOG.length() > 25', n)]), '' if r == 'void' else 'return %s; ' % (pick(VT[r]) if not pick(VT[r]).startswith('{') else 'new %s {1}' % r if r == 'int[]' else 'new String[] {"s"}') if r in VT else 'return null; ')
            if kind == 'interface' and m == 'public ' : body = ';' if False else body; m = 'default '
            if r in ('int[]', 'String[]'): body = body.replace('return {1, 2}', 'return new int[] {1, 2}').replace('return {"p"}', 'return new String[] {"p"}')
            ms.append((m, r, n, ts)); o.append('        %s%s%s%s %s(%s)%s %s' % (self.use('m'), m, tp, r, n, ', '.join('%s%s a%d' % (self.use('p', 0.15), (t[:-2] + '...' if va and k == len(ts) - 1 else t), k) for k, t in enumerate(ts)), pick(['', '', ' throws java.io.IOException', ' throws IllegalStateException']), body))
        if kind == 'class' and chance(0.3): o.append('        @Override public String toString() { return "C%d!"; }' % i)
        o.append('    }'); self.src.append('\n'.join(o))
        return c
    def obj(self, c):
        """an object of a class"""
        if c['kind'] == 'enum': return 'C%d.%s' % (c['i'], pick('XYZ'))
        if c['kind'] == 'interface': return 'new C%d() { }' % c['i']
        if c['kind'] == 'record': return 'new C%d(%s)' % (c['i'], ', '.join(self.val(t) for t in c['cts'][0]))
        return 'new C%d%s()%s' % (c['i'], '<>' if c['tv'] else '', ' { }' if 'abstract' in c['mod'] else '')
    def val(self, t):
        v = pick(VT.get(t, ['null']))
        return v if not v.startswith('{') else 'new %s %s' % (t, v)
    def test(self):
        c = pick(self.cs); i = c['i']; C = 'C%d' % i; a = pick(self.an); A = 'A%d' % a[0]; k = R.randrange(44)
        f = pick(c['fs']) if c['fs'] else None; m = pick(c['ms']) if c['ms'] else None
        lit = lambda t: {'List<String>': 'List', 'Map<String, Integer>': 'Map', 'Optional<String>': 'Optional', 'List<? extends Number>': 'List', 'Set<Level>': 'Set', 'T': 'Object' if 'extends' not in c['tv'] else 'Comparable', 'List<T>': 'List'}.get(t, t) + '.class'
        sig = ''.join(', ' + lit(t) for t in m[3]) if m else ''
        if k < 3: return 'return G.names(%s.class.getAnnotations()) + "|" + G.names(%s.class.getDeclaredAnnotations());' % (C, C)
        if k == 3: return 'return %s.class.isAnnotationPresent(%s.class) + "" + %s.class.getAnnotation(%s.class);' % (C, A, C, A)
        if k == 4: return 'return %s.class.getAnnotationsByType(%s.class).length + "" + G.names(%s.class.getAnnotationsByType(%s.class));' % (C, A, C, A)
        if k == 5: return 'var s = new StringBuilder();\n        for (Method x : G.methods(%s.class)) { %s y = x.getAnnotation(%s.class); if (y != null) s.append(x.getName()).append(y%s).append(\';\'); }\n        return s;' % (C, A, A, pick(['.%s()' % e for e, (t, d) in a[1].items() if '[]' not in t] + ['']))
        if k == 6: return 'var s = new StringBuilder();\n        for (Field x : G.fields(%s.class)) { for (Annotation y : x.getAnnotations()) s.append(x.getName()).append(y.annotationType().getSimpleName()).append(y).append(\';\'); }\n        return s;' % C
        if k == 7: return 'var s = new StringBuilder();\n        for (Method x : G.methods(%s.class)) for (Parameter p : x.getParameters()) s.append(x.getName()).append(p.getType().getSimpleName()).append(G.names(p.getAnnotations())).append(p.isVarArgs()).append(\';\');\n        return s;' % C
        if k == 8: return 'var s = new StringBuilder();\n        for (Constructor<?> x : G.ctors(%s.class)) s.append(x).append(x.getParameterCount()).append(G.names(x.getAnnotations())).append(Modifier.toString(x.getModifiers())).append(\';\');\n        return s;' % C
        if k < 11: return 'var s = new StringBuilder();\n        for (Method x : G.methods(%s.class)) s.append(x%s).append(\';\');\n        return s;' % (C, pick(['', '.toGenericString()', '.getReturnType().getSimpleName()', '.getGenericReturnType()', '.getModifiers()', '.getParameterTypes().length', '.isVarArgs()', '.isDefault()']))
        if k < 13: return 'var s = new StringBuilder();\n        for (Field x : G.fields(%s.class)) s.append(x%s).append(\';\');\n        return s;' % (C, pick(['', '.toGenericString()', '.getType().getName()', '.getGenericType().getTypeName()', '.getModifiers()', '.getDeclaringClass().getSimpleName()']))
        if k == 13 and f: return 'Field x = %s.class.getDeclaredField("%s");\n        x.setAccessible(true);\n        Object o = %s;\n        return G.text(x.get(o)) + Modifier.toString(x.getModifiers());' % (C, f[2], self.obj(c))
        if k == 14 and f: return 'Field x = %s.class.getDeclaredField("%s");\n        x.setAccessible(true);\n        Object o = %s;\n        x.set(o, %s);\n        return G.text(x.get(o)) + ((%s) o).%s;' % (C, f[2], self.obj(c), self.val(pick([f[1], f[1], 'int', 'String'])), C, f[2] if 'List' not in f[1] and '[]' not in f[1] else 'hashCode() * 0')
        if k < 19 and m: return 'Method x = %s.class.getDeclaredMethod("%s"%s);\n        x.setAccessible(true);\n        return G.text(x.invoke(%s%s)) + x.getReturnType();' % (C, m[2], sig, pick(['null', self.obj(c)]) if 'static' in m[0] else self.obj(c), ''.join(', ' + (self.val(t) if self.val(t) != 'null' else '(Object) null') for t in m[3]))
        if k == 19 and m: return 'try {\n            Method x = %s.class.getMethod("%s"%s);\n            return x.getName() + x.getDeclaringClass().getSimpleName();\n        } catch (NoSuchMethodException e) { return "none " + e.getMessage(); }' % (C, m[2], pick([sig, sig, ', int.class', '']))
        if k == 20: return 'return G.text(%s.class.getDeclaredConstructor().newInstance());' % C
        if k == 21 and c['cts']: return 'Constructor<?> x = %s.class.getDeclaredConstructor(%s);\n        x.setAccessible(true);\n        return G.text(x.newInstance(%s)).replaceAll("@.*", "@");' % (C, ', '.join(lit(t) for t in c['cts'][-1]), ', '.join(self.val(t) if self.val(t) != 'null' else '(Object) null' for t in c['cts'][-1]))
        if k == 22: return 'return %s.class.getSimpleName() + %s.class.getName() + Modifier.toString(%s.class.getModifiers()) + %s.class.getSuperclass() + Arrays.toString(%s.class.getInterfaces()) + %s.class.isInterface() + %s.class.isEnum() + %s.class.isRecord() + %s.class.isMemberClass();' % ((C,) * 9)
        if k == 23: return 'return %s.class.getGenericSuperclass() + Arrays.toString(%s.class.getGenericInterfaces()) + Arrays.toString(%s.class.getTypeParameters()) + %s.class.toGenericString();' % ((C,) * 4)
        if k == 24: return 'if (!%s.class.isRecord()) return "no";\n        var s = new StringBuilder();\n        Object o = %s;\n        for (RecordComponent x : ((Class<?>) %s.class).getRecordComponents()) { x.getAccessor().setAccessible(true); s.append(x).append(x.getGenericType()).append(G.names(x.getAnnotations())).append(G.text(x.getAccessor().invoke(o))); }\n        return s;' % (C, self.obj(c), C)
        if k == 25: return 'return Arrays.toString(((Class<?>) %s.class).getEnumConstants()) + %s.getClass().isAnonymousClass();' % (C, self.obj(c))
        if k == 26: return 'Object o = %s;\n        return %s.class.isInstance(o) + "" + %s.class.isAssignableFrom(o.getClass()) + o.getClass().getSimpleName() + %s.class.cast(o).getClass().getName();' % (self.obj(pick(self.cs)), C, C, 'Object')
        if k == 27:
            e = {n: v for n, v in a[1].items()}
            return '%s x = %s.class.getAnnotation(%s.class);\n        if (x == null) return "none";\n        return x.annotationType().getName()%s + x.equals(%s.class.getAnnotation(%s.class)) + (x.hashCode() == %s.class.getAnnotation(%s.class).hashCode());' % (A, C, A, ''.join(' + "," + G.text(x.%s())' % n for n in e), C, A, C, A)
        if k == 28: return 'var s = new StringBuilder();\n        for (Method x : G.methods(%s.class)) { s.append(x.getName()).append(\'=\').append(G.text(x.getDefaultValue())).append(\' \'); }\n        return s;' % A
        if k == 29: return '@SuppressWarnings("unchecked") Supplier<String> x = (Supplier<String>) Proxy.newProxyInstance(Main.class.getClassLoader(), new Class<?>[] { Supplier.class, Comparable.class }, (p, n, as) -> { G.log(n.getName() + (as == null ? 0 : as.length)); return switch (n.getName()) { case "get" -> "got"; case "compareTo" -> 7; case "toString" -> "px"; default -> null; }; });\n        return x.get() + x + ((Comparable<Object>) x).compareTo("a") + Proxy.isProxyClass(x.getClass());'.replace('Main', 'Rf%d' % self.n)
        if k == 30: return 'Object x = Array.newInstance(%s, %s);\n        Array.set(x, 1, %s);\n        return Array.getLength(x) + G.text(x) + x.getClass().getName();' % pick([('int.class', '3', '5'), ('String.class', '2', '"s"'), (C + '.class', '2', 'null'), ('int[].class', '2', 'new int[] {1}'), ('double.class', '2', '1'), ('Level.class', '2', 'Level.LOW'), ('char.class', '2', "'x'"), ('int.class', '2', '"no"'), ('long.class', '2', '5')])
        if k == 31: return 'Method x = %s.class.getMethod(%s);\n        return G.text(x.invoke(%s)) + x;' % pick([('String', '"length"', '"abc"'), ('String', '"substring", int.class, int.class', '"hello", 1, 3'), ('List', '"size"', 'List.of(1, 2)'), ('Integer', '"parseInt", String.class', 'null, "12"'), ('String', '"valueOf", Object.class', 'null, 5'), ('Map', '"get", Object.class', 'Map.of("a", 1), "a"'), ('Math', '"max", int.class, int.class', 'null, 3, 4'), ('String', '"charAt", int.class', '"ab", 7')])
        if k == 32 and m: return 'Method x = %s.class.getDeclaredMethod("%s"%s);\n        x.setAccessible(true);\n        try { return G.text(x.invoke(%s%s)); } catch (InvocationTargetException e) { return "in " + e.getCause() + e.getMessage(); } catch (IllegalArgumentException | NullPointerException e) { return "arg " + e.getClass().getSimpleName(); }' % (C, m[2], sig, pick([self.obj(c), 'null', '"other"']), ''.join(', ' + pick([self.val(t), '1', '"w"']).replace('null', '(Object) null') for t in m[3]))
        if k == 33: return 'return Stream.of(%s.class.getMethods()).filter(x -> x.getDeclaringClass() != Object.class).map(Method::getName).filter(x -> x.startsWith("m")).sorted().collect(Collectors.joining(","));' % C
        if k == 34: return 'return G.json(%s);' % self.obj(c)
        if k == 35: return 'return G.copy(%s);' % self.obj(pick([x for x in self.cs if x['kind'] == 'class'])) if True else ''
        if k == 36: return 'return Class.forName("Rf%d$%s").getSimpleName() + Class.forName("%s").getName();' % (self.n, C, pick(['java.util.ArrayList', 'java.lang.Nope', 'Rf%d$Level' % self.n]))
        if k == 37: return 'var s = new StringBuilder();\n        for (Class<?> x = %s.getClass(); x != null; x = x.getSuperclass()) s.append(x.getSimpleName()).append(G.names(x.getDeclaredAnnotations())).append(\'>\');\n        return s;' % self.obj(c)
        if k == 38: return 'return %s.class.getDeclaredClasses().length + %s.class.getEnclosingClass().getSimpleName() + %s.class.getPackageName() + %s.class.getTypeName();' % ((C,) * 4)
        if k == 39 and m: return 'MethodHandles.Lookup l = MethodHandles.lookup();\n        MethodHandle h = l.%s(%s.class, "%s", MethodType.methodType(%s%s));\n        try { return "" + h.type(); } catch (Throwable e) { return "x" + e; }' % ('findStatic' if 'static' in m[0] else 'findVirtual', C, m[2], lit(m[1]), sig)
        if k == 40: return 'return Modifier.toString(%d) + Modifier.isStatic(%d) + %s.class.getMethod("wait", long.class).getModifiers();' % (R.randrange(2048), R.randrange(64), C)
        if k == 41: return 'var x = G.methods(%s.class).stream().collect(Collectors.groupingBy(y -> Modifier.isStatic(y.getModifiers()), TreeMap::new, Collectors.mapping(y -> y.getName() + y.getParameterCount(), Collectors.toCollection(TreeSet::new))));\n        return x;' % C
        if k == 42 and f: return 'Field x = %s.class.getDeclaredField("%s");\n        Type y = x.getGenericType();\n        return y instanceof ParameterizedType p ? p.getRawType() + Arrays.toString(p.getActualTypeArguments()) + p.getOwnerType() : y instanceof TypeVariable<?> v ? v.getName() + Arrays.toString(v.getBounds()) : y + "";' % (C, f[2])
        return 'var s = new TreeMap<String, Object>();\n        for (Method x : G.methods(%s.class)) if (x.getParameterCount() == 0 && x.getReturnType() != void.class) { x.setAccessible(true); try { s.put(x.getName(), G.text(x.invoke(%s))); } catch (InvocationTargetException e) { s.put(x.getName(), e.getCause().getMessage()); } }\n        return s;' % (C, self.obj(c))
SHARED = '''    enum Level { LOW, MID { public String toString() { return "mid"; } }, HIGH }
    @Retention(RetentionPolicy.RUNTIME) @interface Tag { String value() default "none"; int n() default 1; }
    interface Konst { String NAME = "konst"; int N = 9; }
    interface Body { Object get() throws Exception; }
    static class G {
        static final StringBuilder LOG = new StringBuilder();
        static void log(Object o) { LOG.append(o).append(' '); }
        static String text(Object o) {
            if (o == null) return "null";
            if (o.getClass().isArray()) { var j = new StringJoiner(",", "[", "]"); for (int i = 0; i < Array.getLength(o); i++) j.add(text(Array.get(o, i))); return j.toString(); }
            return o.toString().replaceAll("@[0-9a-f]+$", "@");
        }
        static String names(Annotation[] as) { return Stream.of(as).map(Object::toString).collect(Collectors.joining(" ", "<", ">")); }
        static List<Method> methods(Class<?> c) { return Stream.of(c.getDeclaredMethods()).filter(m -> !m.isSynthetic()).sorted(Comparator.comparing(Method::getName).thenComparing(Method::getParameterCount).thenComparing(Method::toString)).toList(); }
        static List<Field> fields(Class<?> c) { return Stream.of(c.getDeclaredFields()).filter(f -> !f.isSynthetic()).sorted(Comparator.comparing(Field::getName)).toList(); }
        static List<Constructor<?>> ctors(Class<?> c) { List<Constructor<?>> l = new ArrayList<>(List.of(c.getDeclaredConstructors())); l.removeIf(Constructor::isSynthetic); l.sort(Comparator.comparing(Object::toString)); return l; }
        static String json(Object o) throws Exception {
            if (o == null || o instanceof Number || o instanceof Boolean) return String.valueOf(o);
            if (o instanceof CharSequence || o instanceof Character || o instanceof Enum<?>) return "\\"" + o + "\\"";
            if (o instanceof Map<?, ?> m) { var j = new StringJoiner(",", "{", "}"); for (var e : m.entrySet()) j.add(json(e.getKey()) + ":" + json(e.getValue())); return j.toString(); }
            if (o instanceof Iterable<?> l) { var j = new StringJoiner(",", "[", "]"); for (Object x : l) j.add(json(x)); return j.toString(); }
            if (o.getClass().isArray()) { var j = new StringJoiner(",", "[", "]"); for (int i = 0; i < Array.getLength(o); i++) j.add(json(Array.get(o, i))); return j.toString(); }
            if (o instanceof Optional<?> p) return json(p.orElse(null));
            var j = new StringJoiner(",", "{", "}");
            for (Class<?> c = o.getClass(); c != Object.class && c != Record.class; c = c.getSuperclass()) for (Field f : fields(c)) { if (Modifier.isStatic(f.getModifiers()) || Modifier.isTransient(f.getModifiers())) continue; f.setAccessible(true); j.add("\\"" + f.getName() + "\\":" + json(f.get(o))); }
            return j.toString();
        }
        static String copy(Object o) throws Exception {
            Class<?> c = o.getClass(); if (c.isAnonymousClass()) c = c.getSuperclass();
            Constructor<?> k = c.getDeclaredConstructor(); k.setAccessible(true); Object n = k.newInstance(); int count = 0;
            for (Field f : fields(c)) { int m = f.getModifiers(); if (Modifier.isStatic(m) || Modifier.isFinal(m)) continue; f.setAccessible(true); f.set(n, f.get(o)); count++; if (!Objects.equals(f.get(n), f.get(o))) return "differs " + f; }
            return count + n.getClass().getSimpleName();
        }
        static void run(int n, Body t) { LOG.setLength(0); String r; try { r = text(t.get()); } catch (Exception e) { r = e.getClass().getName() + (e instanceof NullPointerException || e instanceof ClassCastException ? "" : " " + e.getMessage()) + (e.getCause() == null ? "" : " of " + e.getCause()); } System.out.println("t" + n + " " + r + (LOG.length() > 0 ? " log " + LOG : "")); }
    }'''
def program(n, tests):
    p = P(n); name = 'Rf%d' % n
    o = ['import java.lang.annotation.*;', 'import java.lang.invoke.*;', 'import java.lang.reflect.*;', 'import java.util.*;', 'import java.util.function.*;', 'import java.util.stream.*;', 'public class %s {' % name, SHARED] + p.src
    for i in range(tests): o += ['    //<<%d' % i, '    static Object t%d() throws Exception {' % i, '        ' + p.test(), '    }', '    //>>%d' % i]
    o += ['    public static void main(String[] args) {'] + ['        G.run(%d, %s::t%d); //==%d' % (i, name, i, i) for i in range(tests)] + ['    }', '}']
    return name, '\n'.join(o)
if __name__ == '__main__':
    seed, programs, tests, out = int(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
    R.seed(seed)
    with open(out, 'w') as f:
        for n in range(programs):
            name, src = program(n, tests)
            f.write('//// %s\n%s\n' % (name, src))
