package am.ik.rontolisp.macro;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import am.ik.rontolisp.LispVal;
import am.ik.rontolisp.reader.Features;
import am.ik.rontolisp.reader.LispReader;
import org.jspecify.annotations.Nullable;

/**
 * The runtime of classes made at RUN time ({@code dynamic-classes.lisp}): a class
 * metaobject a program instantiates from a metaclass after the static class tables were
 * built, whose instances carry their class and its class precedence list
 * ({@code ClosRegistry.DYNAMIC_OBJECT_TAG}) for the dispatchers, {@code class-of} and
 * {@code subtypep} to consult.
 *
 * <p>
 * Lisp source read with the real {@link LispReader}, like {@link MopProtocol}: the
 * compile paths prepend {@link #forms(boolean)} from
 * {@code LispMacroExpander.expandTopLevelDefinitions} when a program carries a
 * {@code :metaclass} defclass and an {@code allocate-instance} reference; the interpreter
 * evaluates the same forms when it first meets a class made at run time.
 */
public final class DynamicClasses {

	/**
	 * The feature {@code dynamic-classes.lisp} is read with beside {@link MopProtocol},
	 * whose class precedence lists it then uses.
	 */
	private static final String MOP_PROTOCOL = "rontolisp-mop-protocol";

	@Nullable private static volatile List<LispVal> forms;

	@Nullable private static volatile List<LispVal> mopForms;

	private DynamicClasses() {
	}

	/**
	 * The runtime's definition forms, in definition order. Parsed once and cached; the
	 * list is immutable.
	 * @param mopProtocol whether {@link MopProtocol} is loaded with it
	 * @return the definitions
	 */
	public static List<LispVal> forms(boolean mopProtocol) {
		List<LispVal> cached = mopProtocol ? mopForms : forms;
		if (cached == null) {
			cached = List.copyOf(LispReader.readAllFromString(readSource(),
					mopProtocol ? Features.INTERPRETER.with(List.of(MOP_PROTOCOL)) : Features.INTERPRETER));
			if (mopProtocol) {
				mopForms = cached;
			}
			else {
				forms = cached;
			}
		}
		return cached;
	}

	private static String readSource() {
		try (InputStream in = DynamicClasses.class.getResourceAsStream("dynamic-classes.lisp")) {
			if (in == null) {
				throw new IllegalStateException("dynamic-classes.lisp is missing from the classpath");
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
