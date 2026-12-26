package am.ik.rontolisp.codegen.jvm;

import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.lang.classfile.constantpool.Utf8Entry;

import am.ik.jvm.AccessFlag;
import am.ik.jvm.ConstantPool;
import am.ik.jvm.MethodCode;

/**
 * Builds the {@code _randomByte} and {@code _randomLong} runtime helpers backing the
 * internal {@code rontolisp::%random-byte} and {@code rontolisp::%random-long}
 * primitives: one cryptographically strong byte (0-255), and eight as a signed integer,
 * as a boxed {@code Long}, drawn from a lazily created {@code java.security.SecureRandom}
 * held in the static {@code _secureRandom} field.
 *
 * <p>
 * Each is emitted ONLY when the program references its primitive (like the socket and
 * fetch runtimes), so a program that does not ask for cryptographic entropy keeps
 * byte-identical output and never loads {@code java.security} classes. The generator is
 * created once per process and reused: a fresh {@code SecureRandom} per byte would reseed
 * from the OS on every call.
 */
final class JvmSecureRandomRuntimeBuilder {

	static final String FIELD = "_secureRandom";

	static final String FIELD_DESC = "Ljava/security/SecureRandom;";

	static final String BYTE_METHOD = "_randomByte";

	static final String LONG_METHOD = "_randomLong";

	static final String DESC = "()Ljava/lang/Object;";

	/** An emitted helper: its name/descriptor plus the body, and the field of both. */
	record SecureRandomRuntime(Utf8Entry name, Utf8Entry desc, MethodCode code, Utf8Entry fieldName,
			Utf8Entry fieldDesc) {
	}

	private JvmSecureRandomRuntimeBuilder() {
	}

	static int fieldAccessFlags() {
		return AccessFlag.ACC_PRIVATE | AccessFlag.ACC_STATIC;
	}

	static SecureRandomRuntime build(ConstantPool cp, ClassEntry thisClass, MethodRefEntry longValueOf, String method) {
		boolean wide = LONG_METHOD.equals(method);
		Utf8Entry fieldName = cp.utf8Entry(FIELD);
		Utf8Entry fieldDesc = cp.utf8Entry(FIELD_DESC);
		FieldRefEntry field = cp.fieldRef(thisClass, fieldName, fieldDesc);
		ClassEntry secureRandomClass = cp.classEntry("java/security/SecureRandom");
		MethodRefEntry init = cp.methodRef(secureRandomClass, "<init>", "()V");
		MethodRefEntry next = wide ? cp.methodRef(secureRandomClass, "nextLong", "()J")
				: cp.methodRef(secureRandomClass, "nextInt", "(I)I");
		MethodCode code = new MethodCode();
		// if (_secureRandom == null) _secureRandom = new SecureRandom();
		code.getstatic(field);
		MethodCode.Label ifInit = code.newLabel();
		code.ifnonnull(ifInit);
		code.new_(secureRandomClass);
		code.dup();
		code.invokespecial(init);
		code.putstatic(field);
		code.labelBinding(ifInit);
		// return Long.valueOf(_secureRandom.nextInt(256)), or of its nextLong()
		code.getstatic(field);
		if (wide) {
			code.invokevirtual(next);
		}
		else {
			code.loadConstant(256);
			code.invokevirtual(next);
			code.i2l();
		}
		code.invokestatic(longValueOf);
		code.areturn();
		return new SecureRandomRuntime(cp.utf8Entry(method), cp.utf8Entry(DESC), code, fieldName, fieldDesc);
	}

}
