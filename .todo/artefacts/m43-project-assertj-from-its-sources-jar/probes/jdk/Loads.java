import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;

// Which classes are asked for by name, under a JDK: the classes of the class path are
// defined by a loader that prints each request made through Class.forName, with the
// frames of the request (no source is read: what the JVM's own stack says).
public class Loads {

	public static void main(String[] args) throws Exception {
		String[] paths = args[0].split(":");
		URL[] urls = new URL[paths.length];
		for (int i = 0; i < paths.length; i++) {
			urls[i] = Path.of(paths[i]).toUri().toURL();
		}
		ClassLoader loader = new URLClassLoader(urls, ClassLoader.getPlatformClassLoader()) {
			@Override
			protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
				if (StackWalker.getInstance()
					.walk(frames -> frames.anyMatch(frame -> frame.getClassName().equals("java.lang.Class")
							&& frame.getMethodName().equals("forName")))) {
					System.out.println("load " + name);
					StackWalker.getInstance().forEach(frame -> {
						if (!frame.getClassName().startsWith("java.") && !frame.getClassName().startsWith("jdk.")
								&& !frame.getClassName().startsWith("Loads")) {
							System.out.println("  " + frame);
						}
					});
				}
				return super.loadClass(name, resolve);
			}
		};
		loader.loadClass(args[1]).getMethod("main", String[].class).invoke(null, (Object) new String[0]);
	}

}
