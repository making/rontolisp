import java.lang.classfile.*;
import java.lang.classfile.attribute.*;
import java.util.zip.*;

// java Insns.java JAR...: per jar, the program classes' (not am/) instructions, stack-map frames,
// code bytes and methods, read through java.lang.classfile.
public class Insns {
    public static void main(String[] a) throws Exception {
        for (String jar : a) {
            long insns = 0, frames = 0, code = 0, methods = 0;
            try (ZipFile z = new ZipFile(jar)) {
                var en = z.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    if (!e.getName().endsWith(".class") || e.getName().startsWith("am/")) continue;
                    ClassModel cm = ClassFile.of().parse(z.getInputStream(e).readAllBytes());
                    for (MethodModel m : cm.methods()) {
                        var c = m.findAttribute(Attributes.code());
                        if (c.isEmpty()) continue;
                        methods++;
                        code += c.get().codeLength();
                        for (CodeElement ce : c.get()) if (ce instanceof Instruction) insns++;
                        var smt = c.get().findAttribute(Attributes.stackMapTable());
                        if (smt.isPresent()) frames += smt.get().entries().size();
                    }
                }
            }
            System.out.printf("%s: %,d instructions, %,d frames, %,d B of code, %,d methods%n", jar, insns, frames, code, methods);
        }
    }
}
