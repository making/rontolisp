package p;

import java.io.IOException;
import java.nio.file.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.*;
import org.junit.jupiter.api.io.*;

class Factory implements TempDirFactory {
	static int made;
	final int number = ++made;
	Path dir;
	Factory() {
		System.out.println("  new factory#" + number);
	}
	@Override
	public Path createTempDirectory(AnnotatedElementContext e, ExtensionContext c) throws IOException {
		System.out.println("  create factory#" + number + " " + e.getAnnotatedElement() + " in " + c.getDisplayName()
				+ " instance=" + c.getTestInstance().isPresent() + " method=" + c.getTestMethod().isPresent());
		dir = Files.createTempDirectory("mine");
		return dir;
	}
	@Override
	public void close() {
		System.out.println("  close factory#" + number + " exists=" + Files.exists(dir));
	}
}

@TestMethodOrder(MethodOrderer.MethodName.class)
class ModesTest {
	ModesTest(@TempDir(factory = Factory.class) Path made) {
		System.out.println("  constructor");
	}

	@BeforeAll
	static void all(@TempDir(factory = Factory.class) Path dir) {
		System.out.println("  before all");
	}

	@BeforeEach
	void each(@TempDir(factory = Factory.class) Path dir) {
		System.out.println("  before each");
	}

	@Test
	void a01(@TempDir(factory = Factory.class, cleanup = CleanupMode.NEVER) Path dir) {
		System.out.println("  a01");
	}

	@Test
	void a02(@TempDir(factory = Factory.class, cleanup = CleanupMode.ON_SUCCESS) Path dir) {
		System.out.println("  a02");
		throw new AssertionError("failed");
	}
}
