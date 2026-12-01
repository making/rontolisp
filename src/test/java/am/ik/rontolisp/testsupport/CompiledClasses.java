package am.ik.rontolisp.testsupport;

import java.util.HashMap;
import java.util.Map;

import am.ik.rontolisp.cli.JvmSourceCompiler;

/**
 * A class loader holding a compiled program in memory: its class and the classes that
 * travel beside it ({@link JvmSourceCompiler.Result#runtimeClasses()}), among them the
 * {@code $PartN} classes of a program split past one class's limits. A class its parent
 * finds comes from the parent.
 */
public final class CompiledClasses extends ClassLoader {

	private final Map<String, byte[]> classes = new HashMap<>();

	/**
	 * @param result the compiled program
	 * @param parent the loader asked first
	 */
	public CompiledClasses(JvmSourceCompiler.Result result, ClassLoader parent) {
		super(parent);
		this.classes.put(result.className(), result.classBytes());
		result.runtimeClasses().forEach((path, bytes) -> {
			if (path.endsWith(".class")) {
				this.classes.put(path.substring(0, path.length() - ".class".length()).replace('/', '.'), bytes);
			}
		});
	}

	/**
	 * The program's own class files: its class and its {@code $PartN} classes, by binary
	 * name.
	 * @param result the compiled program
	 * @return the class files, the program's class first
	 */
	public static Map<String, byte[]> programClasses(JvmSourceCompiler.Result result) {
		Map<String, byte[]> program = new java.util.LinkedHashMap<>();
		program.put(result.className(), result.classBytes());
		String parts = result.internalClassName() + "$Part";
		result.runtimeClasses().forEach((path, bytes) -> {
			if (path.startsWith(parts) && path.endsWith(".class")) {
				program.put(path.substring(0, path.length() - ".class".length()).replace('/', '.'), bytes);
			}
		});
		return program;
	}

	@Override
	protected Class<?> findClass(String name) throws ClassNotFoundException {
		byte[] bytes = this.classes.get(name);
		if (bytes == null) {
			throw new ClassNotFoundException(name);
		}
		return defineClass(name, bytes, 0, bytes.length);
	}

}
