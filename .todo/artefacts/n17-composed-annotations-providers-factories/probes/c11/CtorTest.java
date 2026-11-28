package p;

import java.io.IOException;
import java.nio.file.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.*;
import org.junit.jupiter.api.io.*;

class Failing implements TempDirFactory {
	@Override
	public Path createTempDirectory(AnnotatedElementContext e, ExtensionContext c) throws IOException {
		throw new IOException("no directory");
	}
}

class CtorTest {
	CtorTest(@TempDir(factory = Failing.class) Path made) {
	}

	@Test
	void a01() {
	}
}
