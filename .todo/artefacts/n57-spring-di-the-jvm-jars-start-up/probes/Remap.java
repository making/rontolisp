import java.lang.classfile.*;
import java.lang.classfile.constantpool.*;
import java.lang.classfile.instruction.*;
import java.lang.constant.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

// Remap IN.jar OUT.jar ASSIGN.tsv: ASSIGN lines "owner \t name \t newOwner [\t newName]" move (and rename) a static method
// (every overload of the name) to newOwner (a class made if absent); every invokestatic and method handle
// naming it is retargeted. A probe of class placement, not a tool of the build.
public class Remap {
    record Key(String owner, String name) {}
    public static void main(String[] a) throws Exception {
        Map<Key, String> move = new HashMap<>();
        Map<Key, String> rename = new HashMap<>();
        for (String line : Files.readAllLines(Path.of(a[2]))) {
            String[] p = line.split("\t");
            if (p.length >= 3) { move.put(new Key(p[0], p[1]), p[2]); rename.put(new Key(p[0], p[1]), p.length > 3 ? p[3] : p[1]); }
        }
        Map<String, byte[]> classes = new LinkedHashMap<>();
        Map<String, byte[]> other = new LinkedHashMap<>();
        try (ZipFile z = new ZipFile(a[0])) {
            var en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                byte[] b = z.getInputStream(e).readAllBytes();
                if (e.getName().endsWith(".class") && !e.getName().contains("/")) classes.put(e.getName(), b);
                else other.put(e.getName(), b);
            }
        }
        Set<ClassDesc> known = new HashSet<>();
        for (String n : classes.keySet()) known.add(ClassDesc.ofInternalName(n.substring(0, n.length() - 6)));
        for (String o : move.values()) known.add(ClassDesc.ofInternalName(o));
        ClassHierarchyResolver res = ClassHierarchyResolver.defaultResolver().orElse(cd -> {
            if (known.contains(cd) && !classes.containsKey(cd.descriptorString().substring(1, cd.descriptorString().length() - 1) + ".class")) return ClassHierarchyResolver.ClassHierarchyInfo.ofClass(ConstantDescs.CD_Object);
            return null;
        }).orElse(ClassHierarchyResolver.ofResourceParsing(cd -> {
            String n = cd.descriptorString().substring(1, cd.descriptorString().length() - 1) + ".class";
            byte[] b = classes.containsKey(n) ? classes.get(n) : other.get(n);
            return b == null ? null : new ByteArrayInputStream(b);
        }));
        ClassFile cf = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(res), ClassFile.ConstantPoolSharingOption.NEW_POOL);
        CodeTransform retarget = (cb, el) -> {
            if (el instanceof InvokeInstruction ii && ii.opcode() == Opcode.INVOKESTATIC) {
                String nw = move.get(new Key(ii.owner().asInternalName(), ii.name().stringValue()));
                if (nw != null) { cb.invoke(Opcode.INVOKESTATIC, ClassDesc.ofInternalName(nw), rename.get(new Key(ii.owner().asInternalName(), ii.name().stringValue())), ii.typeSymbol(), false); return; }
            }
            if (el instanceof ConstantInstruction.LoadConstantInstruction lc && lc.constantEntry() instanceof MethodHandleEntry mh) {
                MemberRefEntry r = mh.reference();
                String nw = move.get(new Key(r.owner().asInternalName(), r.name().stringValue()));
                if (nw != null) {
                    cb.ldc(MethodHandleDesc.ofMethod(DirectMethodHandleDesc.Kind.STATIC, ClassDesc.ofInternalName(nw), rename.get(new Key(r.owner().asInternalName(), r.name().stringValue())), MethodTypeDesc.ofDescriptor(r.type().stringValue())));
                    return;
                }
            }
            cb.with(el);
        };
        Map<MethodModel, String> newName = new IdentityHashMap<>();
        Map<String, List<MethodModel>> moved = new LinkedHashMap<>();
        Map<String, Integer> version = new HashMap<>();
        Map<String, byte[]> out = new LinkedHashMap<>();
        for (var en : classes.entrySet()) {
            ClassModel cm = cf.parse(en.getValue());
            String owner = cm.thisClass().asInternalName();
            version.put(owner, cm.majorVersion());
            for (MethodModel m : cm.methods()) {
                String nw = move.get(new Key(owner, m.methodName().stringValue()));
                if (nw != null && !nw.equals(owner)) { moved.computeIfAbsent(nw, k -> new ArrayList<>()).add(m); newName.put(m, rename.get(new Key(owner, m.methodName().stringValue()))); }
            }
            byte[] b = cf.transformClass(cm, (clb, el) -> {
                if (el instanceof MethodModel m && owner.equals(move.get(new Key(owner, m.methodName().stringValue())))) {
                    clb.withMethod(clb.constantPool().utf8Entry(rename.get(new Key(owner, m.methodName().stringValue()))), m.methodType(), m.flags().flagsMask(), mb -> {
                        for (MethodElement me : m) {
                            if (me instanceof CodeModel code) mb.transformCode(code, retarget);
                            else mb.with(me);
                        }
                    });
                    return;
                }
                if (el instanceof MethodModel m && move.containsKey(new Key(owner, m.methodName().stringValue()))) return;
                if (el instanceof MethodModel m && m.code().isPresent()) {
                    clb.transformMethod(m, MethodTransform.transformingCode(retarget));
                    return;
                }
                clb.with(el);
            });
            out.put(en.getKey(), b);
        }
        int major = version.values().iterator().next();
        for (var en : moved.entrySet()) {
            ClassDesc cd = ClassDesc.ofInternalName(en.getKey());
            byte[] b = cf.build(cd, clb -> {
                clb.withVersion(major, 0);
                clb.withFlags(ClassFile.ACC_FINAL | ClassFile.ACC_SUPER);
                for (MethodModel m : en.getValue()) {
                    clb.withMethod(clb.constantPool().utf8Entry(newName.get(m)), m.methodType(), m.flags().flagsMask(), mb -> {
                        for (MethodElement me : m) {
                            if (me instanceof CodeModel code) mb.transformCode(code, retarget);
                            else mb.with(me);
                        }
                    });
                }
            });
            out.put(en.getKey() + ".class", b);
        }
        try (ZipOutputStream zo = new ZipOutputStream(new FileOutputStream(a[1]))) {
            for (var en : other.entrySet()) { zo.putNextEntry(new ZipEntry(en.getKey())); zo.write(en.getValue()); zo.closeEntry(); }
            for (var en : out.entrySet()) { zo.putNextEntry(new ZipEntry(en.getKey())); zo.write(en.getValue()); zo.closeEntry(); }
        }
        System.out.println("moved " + move.size() + " names into " + moved.size() + " classes");
    }
}
