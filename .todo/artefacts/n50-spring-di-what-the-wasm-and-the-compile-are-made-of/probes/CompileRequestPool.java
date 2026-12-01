import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.ConstantPoolBuilder;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * What the JIT's compile requests cost the thread that makes them, against the constant pool
 * of the requested method's class. Writes classes {@code P} of {@code HOT} small hot methods,
 * called round after round from {@code main}, whose pool holds {@code N} padding constants
 * besides: {@code String}s (a String and a Utf8 entry each), {@code long}s (two slots each, as
 * many slots as the strings), the strings run once before the hot loop ({@code string-run}),
 * or the strings in a class {@code Q} of their own that nothing runs. Each class runs in a child JVM ({@code java -cp DIR P}, plus the flags given); the
 * median wall time of five runs is printed.
 *
 * <pre>
 * java [-Drounds=2000] [-Druns=5] [-Dlimit=120] [-Dkinds=string,long,string-elsewhere] [-Dns=0,5000,...]
 *     CompileRequestPool.java OUTDIR [JVM flags...]
 * </pre>
 */
public class CompileRequestPool {

	static final int HOT = 1500;

	static final int ROUNDS = Integer.getInteger("rounds", 2000);

	static final int RUNS = Integer.getInteger("runs", 5);

	static final int LIMIT = Integer.getInteger("limit", 120);

	public static void main(String[] args) throws Exception {
		Path dir = Path.of(args[0]);
		List<String> flags = Arrays.asList(args).subList(1, args.length);
		System.out.println("hot methods " + HOT + ", rounds " + ROUNDS + ", flags " + flags);
		String[] kinds = System.getProperty("kinds", "string,long,string-elsewhere").split(",");
		int[] ns = Arrays.stream(System.getProperty("ns", "0,5000,10000,20000,30000").split(","))
			.mapToInt(Integer::parseInt)
			.toArray();
		for (String kind : kinds) {
			for (int n : ns) {
				if (n == 0 && !kind.equals("string")) {
					continue;
				}
				Path out = dir.resolve(kind + "-" + n);
				Files.createDirectories(out);
				write(out, kind, n);
				double[] times = new double[RUNS];
				String line = null;
				for (int r = 0; r < times.length; r++) {
					List<String> command = new ArrayList<>(List.of("java"));
					command.addAll(flags);
					command.addAll(List.of("-cp", out.toString(), "P"));
					long start = System.nanoTime();
					Process process = new ProcessBuilder(command).redirectErrorStream(true)
						.redirectOutput(out.resolve("out.txt").toFile())
						.start();
					if (!process.waitFor(LIMIT, java.util.concurrent.TimeUnit.SECONDS)) {
						process.destroyForcibly().waitFor();
					}
					times[r] = (System.nanoTime() - start) / 1e9;
					line = Files.readString(out.resolve("out.txt")).strip();
				}
				Arrays.sort(times);
				System.out.printf("%-17s N=%5d  median %.3f s  min %.3f s  (%s)%n", kind, n, times[RUNS / 2], times[0],
						line.isEmpty() ? "killed past " + LIMIT + " s" : line);
			}
		}
	}

	static void write(Path out, String kind, int n) throws Exception {
		ClassDesc p = ClassDesc.of("P");
		ClassDesc q = ClassDesc.of("Q");
		MethodTypeDesc intToInt = MethodTypeDesc.ofDescriptor("(I)I");
		MethodTypeDesc voidVoid = MethodTypeDesc.ofDescriptor("()V");
		boolean elsewhere = kind.equals("string-elsewhere");
		byte[] bytes = ClassFile.of().build(p, cb -> {
			cb.withFlags(AccessFlag.PUBLIC);
			cb.withSuperclass(ClassDesc.of("java.lang.Object"));
			ConstantPoolBuilder cp = cb.constantPool();
			if (!elsewhere) {
				padding(cb, cp, kind, n);
			}
			for (int h = 0; h < HOT; h++) {
				int salt = h;
				// static int hN(int x) { int s = x; for (int j = 0; j < 64; j++) s = s * 31 + j + salt; return s; }
				cb.withMethodBody("h" + h, intToInt, ClassFile.ACC_STATIC | ClassFile.ACC_PUBLIC, code -> {
					var loop = code.newLabel();
					var done = code.newLabel();
					code.iload(0).istore(1).iconst_0().istore(2);
					code.labelBinding(loop);
					code.iload(2).bipush(64).if_icmpge(done);
					code.iload(1).bipush(31).imul().iload(2).iadd().loadConstant(salt).iadd().istore(1);
					code.iinc(2, 1).goto_(loop);
					code.labelBinding(done);
					code.iload(1).ireturn();
				});
			}
			// main: int acc = 0; for (r < ROUNDS) for (each h) acc += hN(r); print acc
			cb.withMethodBody("main", MethodTypeDesc.ofDescriptor("([Ljava/lang/String;)V"),
					ClassFile.ACC_STATIC | ClassFile.ACC_PUBLIC, code -> {
						var loop = code.newLabel();
						var done = code.newLabel();
						if (kind.equals("string-run")) {
							// every padding string resolved before the hot loop
							for (int start = 0; start < n; start += 15000) {
								code.invokestatic(p, "cold" + start, voidVoid);
							}
						}
						code.iconst_0().istore(1).iconst_0().istore(2);
						code.labelBinding(loop);
						code.iload(2).sipush(ROUNDS).if_icmpge(done);
						for (int h = 0; h < HOT; h++) {
							code.iload(1).iload(2).invokestatic(p, "h" + h, intToInt).iadd().istore(1);
						}
						code.iinc(2, 1).goto_(loop);
						code.labelBinding(done);
						code.getstatic(ClassDesc.of("java.lang.System"), "out", ClassDesc.of("java.io.PrintStream"));
						code.iload(1).invokevirtual(ClassDesc.of("java.io.PrintStream"), "println",
								MethodTypeDesc.ofDescriptor("(I)V"));
						code.return_();
					});
		});
		Files.write(out.resolve("P.class"), bytes);
		if (elsewhere) {
			Files.write(out.resolve("Q.class"), ClassFile.of().build(q, cb -> {
				cb.withFlags(AccessFlag.PUBLIC);
				cb.withSuperclass(ClassDesc.of("java.lang.Object"));
				padding(cb, cb.constantPool(), "string", n);
			}));
		}
	}

	/** Cold methods holding {@code n} constants of the kind, 15,000 a method. */
	static void padding(java.lang.classfile.ClassBuilder cb, ConstantPoolBuilder cp, String kind, int n) {
		for (int start = 0; start < n; start += 15000) {
			int from = start;
			int to = Math.min(n, start + 15000);
			cb.withMethodBody("cold" + start, MethodTypeDesc.ofDescriptor("()V"),
					ClassFile.ACC_STATIC | ClassFile.ACC_PUBLIC, code -> {
						for (int i = from; i < to; i++) {
							if (kind.equals("long")) {
								code.ldc(cp.longEntry(1_000_000_000_000L + i)).pop2();
							}
							else {
								code.ldc(cp.stringEntry("padding string number " + i)).pop();
							}
						}
						code.return_();
					});
		}
	}

}
