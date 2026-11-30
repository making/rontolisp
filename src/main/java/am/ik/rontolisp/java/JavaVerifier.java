package am.ik.rontolisp.java;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.rontolisp.SourceLocation;
import am.ik.rontolisp.java.JavaClass.Field;
import am.ik.rontolisp.java.JavaClass.Method;
import am.ik.rontolisp.java.JavaClass.Source;
import am.ik.rontolisp.java.JavaSyntax.Expression;
import am.ik.rontolisp.java.JavaSyntax.Statement;
import am.ik.rontolisp.java.JavaSyntax.TypeName;
import am.ik.rontolisp.java.JavaType.ArrayType;
import am.ik.rontolisp.java.JavaType.ClassType;
import am.ik.rontolisp.java.JavaType.Primitive;
import am.ik.rontolisp.java.JavaType.Variable;
import am.ik.rontolisp.reader.LispReadException;
import org.jspecify.annotations.Nullable;

/**
 * What a JVM's verification of a class of a library the program uses loads, of the
 * classes missing where the program runs ({@link JavaClass#gone}). A JVM verifies the
 * whole code of a class where it first links it, every method, reached or not; the type
 * checker's assignment of a value of one class type to another loads the classes (JVMS
 * 4.10.1.2, {@code isWideningReference}), and a class whose verification cannot load a
 * class it needs is refused, its code with it (JVMS 5.4.1). JDK 25 measured
 * ({@code .kb/java-frontend.md}, "A library from the source path"): a value of class type
 * {@code S} taken as another type {@code T} -- stored into a field or a local, passed,
 * returned, chosen by a conditional, returned by a lambda -- loads {@code T}, and
 * {@code S} too where {@code T} is a class; {@code Object} as {@code T} loads nothing, an
 * array store loads nothing, and arrays convert element by element. A {@code catch}
 * clause loads its class, a {@code throw} its value's. A cast, a type test, a
 * {@code new}, a class literal, a call on a value of the method's class, a member whose
 * declared type is a type variable (the compiler casts it to where it is taken) load
 * none.
 *
 * <p>
 * Read from the declarations and the bodies alone, the classes known so far: a value
 * whose type is not told from what is written and known (a call no single method of its
 * name and arity answers, a lambda's parameter, what a method of a missing class returns)
 * is taken as one that loads nothing, and what a lambda's body returns is not taken as
 * its function's type. A local is taken as a value stored as its declared type, which a
 * JVM checks where the code branches while the local is in scope.
 */
final class JavaVerifier {

	private static final String OBJECT = "java.lang.Object";

	private static final String THROWABLE = "java.lang.Throwable";

	private final JavaClasses classes;

	private final JavaClass declaration;

	private final JavaClasses.Unit unit;

	private final Source source;

	/** The locals in scope, innermost first, by name: their declared types, erased. */
	private final Deque<Map<String, @Nullable JavaType>> scopes = new ArrayDeque<>();

	/**
	 * The type the body being read returns, erased, or {@code null} where none is told.
	 */
	private @Nullable JavaType returned;

	/** The type variables in scope by name: those of the method being read. */
	private Map<String, JavaSyntax.TypeParameter> typeVariables = Map.of();

	/** What the first loading of a missing class found says, or {@code null}. */
	private JavaClasses.@Nullable Missing found;

	/**
	 * Whether a name is read as a compiler reads it, the files it names declared; else
	 * among the classes known so far.
	 */
	private final boolean resolving;

	/** Whether the code met a class missing where the program runs. */
	private boolean metGone;

	private JavaVerifier(JavaClasses classes, JavaClass declaration, boolean resolving) {
		this.classes = classes;
		this.declaration = declaration;
		this.unit = classes.unit(declaration);
		this.source = java.util.Objects.requireNonNull(declaration.source);
		this.resolving = resolving;
	}

	/**
	 * Why a JVM refuses to link a class of a library the program uses: where its code
	 * makes the verification load a class missing where the program runs, and why that
	 * class is missing; {@code null} for a class whose code loads none. The code is read
	 * among the classes known so far; where it meets a missing class and tells no loading
	 * of it, it is read again with the classes it names declared, which a class that
	 * meets none never has.
	 */
	static JavaClasses.@Nullable Missing refusal(JavaClasses classes, JavaClass declaration) {
		JavaVerifier known = new JavaVerifier(classes, declaration, false);
		known.read();
		if (known.found != null || !known.metGone) {
			return known.found;
		}
		JavaVerifier resolved = new JavaVerifier(classes, declaration, true);
		resolved.read();
		return resolved.found;
	}

	private void read() {
		try {
			verify();
		}
		catch (RuntimeException ex) {
			// what this reading does not follow is taken as loading nothing
		}
	}

	private void verify() {
		JavaSyntax.ClassDeclaration written = java.util.Objects.requireNonNull(this.declaration.declaration);
		for (JavaSyntax.Field field : written.fields()) {
			Expression initializer = field.initializer();
			if (initializer != null && this.found == null) {
				this.scopes.push(new HashMap<>());
				convert(initializer, fieldType(field.name()));
				this.scopes.pop();
			}
		}
		for (JavaSyntax.EnumConstant constant : written.constants()) {
			this.scopes.push(new HashMap<>());
			arguments(constructors(this.declaration), constant.arguments());
			this.scopes.pop();
		}
		for (JavaSyntax.Initializer initializer : written.initializers()) {
			this.scopes.push(new HashMap<>());
			this.returned = null;
			statement(initializer.body());
			this.scopes.pop();
		}
		for (Method method : List.copyOf(this.declaration.methods)) {
			JavaSyntax.Method body = method.declaration;
			if (body == null || body.body() == null || this.found != null) {
				continue;
			}
			Map<String, JavaSyntax.TypeParameter> variables = new HashMap<>();
			for (JavaSyntax.TypeParameter parameter : body.typeParameters()) {
				variables.put(parameter.name(), parameter);
			}
			this.typeVariables = variables;
			Map<String, @Nullable JavaType> parameters = new HashMap<>();
			List<JavaType> types = method.parameters.subList(method.hidden, method.parameters.size());
			for (int i = 0; i < body.parameters().size() && i < types.size(); i++) {
				parameters.put(body.parameters().get(i).name(), erased(types.get(i)));
			}
			this.scopes.push(parameters);
			this.returned = method.isConstructor() ? null : erased(method.returnType);
			statement(java.util.Objects.requireNonNull(body.body()));
			this.scopes.pop();
			this.typeVariables = Map.of();
		}
	}

	// ---- statements

	private void statements(List<Statement> statements) {
		for (Statement each : statements) {
			statement(each);
		}
	}

	private void statement(@Nullable Statement statement) {
		if (statement == null || this.found != null) {
			return;
		}
		switch (statement) {
			case JavaSyntax.Block block -> {
				this.scopes.push(new HashMap<>());
				statements(block.statements());
				this.scopes.pop();
			}
			case JavaSyntax.LocalVariable local -> {
				JavaType declared = local.type().name().equals("var") ? null : type(local.type());
				for (JavaSyntax.Declarator declarator : local.declarators()) {
					Expression initializer = declarator.initializer();
					JavaType type = declared;
					if (initializer != null) {
						JavaType value = declared != null ? convert(initializer, declared) : value(initializer);
						type = declared != null ? declared : value;
					}
					declare(declarator.name(), type);
				}
			}
			case JavaSyntax.ExpressionStatement each -> value(each.expression());
			case JavaSyntax.If branch -> {
				value(branch.condition());
				statement(branch.then());
				statement(branch.otherwise());
			}
			case JavaSyntax.While loop -> {
				value(loop.condition());
				statement(loop.body());
			}
			case JavaSyntax.DoWhile loop -> {
				statement(loop.body());
				value(loop.condition());
			}
			case JavaSyntax.For loop -> {
				this.scopes.push(new HashMap<>());
				statements(loop.initializers());
				value(loop.condition());
				for (Expression update : loop.updates()) {
					value(update);
				}
				statement(loop.body());
				this.scopes.pop();
			}
			case JavaSyntax.ForEach loop -> {
				this.scopes.push(new HashMap<>());
				JavaType iterated = value(loop.iterable());
				JavaType element = loop.type().name().equals("var") ? null : type(loop.type());
				if (iterated instanceof ArrayType array && element != null) {
					loads(array.element(), element, loop.iterable().pos());
				}
				declare(loop.name(),
						element != null ? element : iterated instanceof ArrayType array ? array.element() : null);
				statement(loop.body());
				this.scopes.pop();
			}
			case JavaSyntax.Return exit -> {
				if (exit.value() != null) {
					convert(exit.value(), this.returned);
				}
			}
			case JavaSyntax.Throw exit -> {
				JavaType thrown = value(exit.value());
				if (thrown instanceof ClassType type && !type.declaration().name.equals(THROWABLE)
						&& type.declaration().gone) {
					fail(exit.value().pos(), type.declaration());
				}
			}
			case JavaSyntax.Try attempt -> {
				statement(attempt.body());
				for (JavaSyntax.Catch clause : attempt.catches()) {
					JavaType caught = null;
					for (TypeName written : clause.types()) {
						JavaType type = type(written);
						if (type instanceof ClassType named && named.declaration().gone) {
							fail(written.pos(), named.declaration());
						}
						caught = clause.types().size() == 1 ? type : null;
					}
					this.scopes.push(new HashMap<>());
					declare(clause.name(), caught);
					statement(clause.body());
					this.scopes.pop();
				}
				statement(attempt.finallyBlock());
			}
			case JavaSyntax.Labeled labeled -> statement(labeled.body());
			case JavaSyntax.Yield exit -> value(exit.value());
			case JavaSyntax.Synchronized held -> {
				if (held.lock() != null) {
					value(held.lock());
				}
				statement(held.body());
			}
			case JavaSyntax.Assert check -> {
				value(check.condition());
				if (check.detail() != null) {
					value(check.detail());
				}
			}
			case JavaSyntax.Switch choice -> value(choice);
			// a local class is a class of its own, verified apart
			default -> {
			}
		}
	}

	private void declare(String name, @Nullable JavaType type) {
		java.util.Objects.requireNonNull(this.scopes.peek()).put(name, type);
	}

	// ---- expressions

	/**
	 * Reads an expression taken as a type: where its value's type and the type make the
	 * verification load a class.
	 * @return the type it is taken as, erased
	 */
	private @Nullable JavaType convert(Expression expression, @Nullable JavaType to) {
		if (expression instanceof JavaSyntax.Conditional chosen && to != null) {
			value(chosen.condition());
			convert(chosen.whenTrue(), to);
			convert(chosen.whenFalse(), to);
			return to;
		}
		if (expression instanceof JavaSyntax.ArrayInitializer elements) {
			// each element is an array store
			for (Expression element : elements.elements()) {
				value(element);
			}
			return to;
		}
		JavaType from = value(expression);
		if (from != null && to != null) {
			loads(from, to, expression.pos());
		}
		return to;
	}

	/** Notes a type the code meets: whether it is, or holds, a missing class. */
	private @Nullable JavaType met(@Nullable JavaType type) {
		JavaType element = type;
		while (element instanceof ArrayType array) {
			element = array.element();
		}
		if (element instanceof ClassType named && named.declaration().gone) {
			this.metGone = true;
		}
		return type;
	}

	/**
	 * Reads an expression.
	 * @return its value's type as the verification has it, erased, or {@code null} where
	 * it is not told or a compiler casts it to where it is taken
	 */
	private @Nullable JavaType value(@Nullable Expression expression) {
		if (expression == null || this.found != null) {
			return null;
		}
		return met(valueOf(expression));
	}

	private @Nullable JavaType valueOf(Expression expression) {
		return switch (expression) {
			case JavaSyntax.IntLiteral literal -> literal.isLong() ? Primitive.LONG : Primitive.INT;
			case JavaSyntax.DoubleLiteral literal -> literal.isFloat() ? Primitive.FLOAT : Primitive.DOUBLE;
			case JavaSyntax.CharLiteral literal -> Primitive.CHAR;
			case JavaSyntax.BooleanLiteral literal -> Primitive.BOOLEAN;
			case JavaSyntax.StringLiteral literal -> known("java.lang.String");
			case JavaSyntax.NullLiteral literal -> JavaType.Null.NULL;
			case JavaSyntax.ClassLiteral literal -> known("java.lang.Class");
			case JavaSyntax.This self -> new ClassType(this.declaration, List.of());
			case JavaSyntax.QualifiedThis self -> {
				JavaClass outer = lookup(qualifier(self.qualifier()), self.pos());
				yield outer == null ? null : new ClassType(outer, List.of());
			}
			case JavaSyntax.Name name -> named(name.identifier());
			case JavaSyntax.Select select -> selected(select);
			case JavaSyntax.Call call -> called(call);
			case JavaSyntax.New creation -> created(creation);
			case JavaSyntax.NewArray creation -> {
				for (Expression length : creation.lengths()) {
					value(length);
				}
				JavaType element = type(creation.type());
				JavaType array = element;
				if (array != null) {
					for (int i = 0; i < creation.lengths().size() + creation.type().dimensions(); i++) {
						array = new ArrayType(array);
					}
				}
				if (creation.initializer() != null) {
					convert(creation.initializer(), array);
				}
				yield creation.type().dimensions() > 0 || !creation.lengths().isEmpty() ? array : null;
			}
			case JavaSyntax.ArrayInitializer elements -> {
				for (Expression element : elements.elements()) {
					value(element);
				}
				yield null;
			}
			case JavaSyntax.Index index -> {
				JavaType array = value(index.array());
				value(index.index());
				yield array instanceof ArrayType type ? type.element() : null;
			}
			case JavaSyntax.Unary unary -> {
				value(unary.operand());
				yield null;
			}
			case JavaSyntax.Binary binary -> {
				value(binary.left());
				value(binary.right());
				yield null;
			}
			case JavaSyntax.Assign assignment -> {
				JavaType target = assignment.target() instanceof JavaSyntax.Index index ? null
						: value(assignment.target());
				if (assignment.target() instanceof JavaSyntax.Index index) {
					// an array store loads nothing
					value(index.array());
					value(index.index());
					value(assignment.value());
					yield null;
				}
				if (assignment.operator().equals("=")) {
					yield convert(assignment.value(), target);
				}
				value(assignment.value());
				yield target;
			}
			case JavaSyntax.Conditional chosen -> {
				value(chosen.condition());
				value(chosen.whenTrue());
				value(chosen.whenFalse());
				yield null;
			}
			case JavaSyntax.Cast cast -> {
				value(cast.operand());
				yield type(cast.type());
			}
			case JavaSyntax.InstanceOf test -> {
				value(test.operand());
				pattern(test.pattern());
				yield Primitive.BOOLEAN;
			}
			case JavaSyntax.Lambda lambda -> {
				lambda(lambda);
				yield null;
			}
			case JavaSyntax.Switch choice -> {
				value(choice.selector());
				for (JavaSyntax.SwitchCase branch : choice.cases()) {
					this.scopes.push(new HashMap<>());
					for (Expression constant : branch.constants()) {
						value(constant);
					}
					for (JavaSyntax.Pattern each : branch.patterns()) {
						pattern(each);
					}
					value(branch.guard());
					if (branch.value() != null) {
						value(branch.value());
					}
					statements(branch.body());
					this.scopes.pop();
				}
				yield null;
			}
			case JavaSyntax.ConstructorCall call -> {
				if (call.outer() != null) {
					value(call.outer());
				}
				JavaClass made = call.onSuper() ? this.declaration.superclass : this.declaration;
				if (made != null) {
					arguments(constructors(made), call.arguments());
				}
				else {
					call.arguments().forEach(this::value);
				}
				yield null;
			}
			default -> null;
		};
	}

	private void pattern(JavaSyntax.@Nullable Pattern pattern) {
		switch (pattern) {
			case JavaSyntax.TypePattern typed -> declare(typed.name(), type(typed.type()));
			case JavaSyntax.RecordPattern record -> record.components().forEach(this::pattern);
			case null -> {
			}
		}
	}

	private void lambda(JavaSyntax.Lambda lambda) {
		JavaType around = this.returned;
		// what the function's method returns is not told here
		this.returned = null;
		this.scopes.push(new HashMap<>());
		for (JavaSyntax.Parameter parameter : lambda.parameters()) {
			declare(parameter.name(), parameter.type() == null ? null : type(parameter.type()));
		}
		if (lambda.expression() != null) {
			value(lambda.expression());
		}
		statement(lambda.block());
		this.scopes.pop();
		this.returned = around;
	}

	/**
	 * A simple name read as a value: a local, then a field of the class or of one around
	 * it.
	 */
	private @Nullable JavaType named(String name) {
		for (Map<String, @Nullable JavaType> scope : this.scopes) {
			if (scope.containsKey(name)) {
				return scope.get(name);
			}
		}
		for (JavaClass around = this.declaration; around != null; around = around.outer) {
			Field field = field(around, name);
			if (field != null) {
				return valueType(field.type);
			}
		}
		return null;
	}

	private @Nullable JavaType selected(JavaSyntax.Select select) {
		JavaClass named = className(select.target());
		if (named != null) {
			Field field = field(named, select.name());
			return field == null ? null : valueType(field.type);
		}
		JavaType target = value(select.target());
		if (target instanceof ArrayType && select.name().equals("length")) {
			return Primitive.INT;
		}
		if (target instanceof ClassType type && type.declaration().absent == null) {
			Field field = field(type.declaration(), select.name());
			return field == null ? null : valueType(field.type);
		}
		return null;
	}

	private @Nullable JavaType called(JavaSyntax.Call call) {
		List<JavaClass> owners = new ArrayList<>();
		Expression target = call.target();
		if (target == null) {
			for (JavaClass around = this.declaration; around != null; around = around.outer) {
				owners.add(call.onSuper() && around == this.declaration ? around.superclass : around);
			}
		}
		else if (target instanceof JavaSyntax.Super) {
			owners.add(this.declaration.superclass);
		}
		else {
			JavaClass named = className(target);
			if (named != null) {
				owners.add(named);
			}
			else if (value(target) instanceof ClassType type) {
				owners.add(type.declaration());
			}
		}
		for (JavaClass owner : owners) {
			if (owner == null || owner.absent != null) {
				continue;
			}
			List<Method> candidates = new ArrayList<>();
			methods(owner, call.name(), call.arguments().size(), candidates, new java.util.HashSet<>());
			if (candidates.isEmpty() && owner.isInterface) {
				JavaClass object = this.classes.known(OBJECT, null, this.unit);
				if (object != null) {
					methods(object, call.name(), call.arguments().size(), candidates, new java.util.HashSet<>());
				}
			}
			if (!candidates.isEmpty()) {
				arguments(candidates, call.arguments());
				return candidates.size() == 1 ? valueType(candidates.get(0).returnType) : null;
			}
		}
		call.arguments().forEach(this::value);
		return null;
	}

	private @Nullable JavaType created(JavaSyntax.New creation) {
		if (creation.outer() != null) {
			value(creation.outer());
		}
		JavaType made = type(creation.type());
		if (made instanceof ClassType type && type.declaration().absent == null) {
			arguments(constructors(type.declaration()), creation.arguments());
		}
		else {
			creation.arguments().forEach(this::value);
		}
		// an anonymous class's body is a class of its own, verified apart; its value is
		// of that class
		return creation.body() != null ? null : made;
	}

	/**
	 * Reads the arguments of a call of one of the candidates: each as the parameter takes
	 * it, where the candidates of the arguments' number agree on its erasure. The
	 * arguments a variable arity method's array holds are array stores.
	 */
	private void arguments(List<Method> candidates, List<Expression> arguments) {
		for (int i = 0; i < arguments.size(); i++) {
			JavaType taken = null;
			boolean agreed = true;
			for (Method candidate : candidates) {
				List<JavaType> parameters = candidate.parameters.subList(candidate.hidden, candidate.parameters.size());
				if (candidate.varargs && i >= parameters.size() - 1 || i >= parameters.size()) {
					agreed = false;
					break;
				}
				JavaType parameter = erased(parameters.get(i));
				if (parameter == null || taken != null && !same(taken, parameter)) {
					agreed = false;
					break;
				}
				taken = parameter;
			}
			if (agreed && taken != null) {
				convert(arguments.get(i), taken);
			}
			else {
				value(arguments.get(i));
			}
		}
	}

	private static boolean same(JavaType a, JavaType b) {
		if (a instanceof ClassType x && b instanceof ClassType y) {
			return x.declaration() == y.declaration();
		}
		if (a instanceof ArrayType x && b instanceof ArrayType y) {
			return same(x.element(), y.element());
		}
		return a.equals(b);
	}

	/**
	 * The methods of a name a class has, declared or inherited, that take a number of
	 * arguments.
	 */
	private static void methods(JavaClass owner, String name, int count, List<Method> into, Set<JavaClass> seen) {
		if (!seen.add(owner) || owner.absent != null) {
			return;
		}
		for (Method method : owner.methods) {
			int arity = method.parameters.size() - method.hidden;
			if (method.name.equals(name) && (arity == count || method.varargs && count >= arity - 1)
					&& into.stream().noneMatch(known -> known.signature().equals(method.signature()))) {
				into.add(method);
			}
		}
		if (owner.superclass != null) {
			methods(owner.superclass, name, count, into, seen);
		}
		if (owner.intrinsicSuperclass != null) {
			methods(owner.intrinsicSuperclass, name, count, into, seen);
		}
		for (JavaClass implemented : owner.interfaces) {
			methods(implemented, name, count, into, seen);
		}
	}

	private static List<Method> constructors(JavaClass made) {
		List<Method> constructors = new ArrayList<>();
		for (Method method : made.methods) {
			if (method.isConstructor()) {
				constructors.add(method);
			}
		}
		return constructors;
	}

	private static @Nullable Field field(JavaClass owner, String name) {
		for (JavaClass type = owner; type != null && type.absent == null; type = type.superclass) {
			for (Field field : type.fields) {
				if (field.name.equals(name)) {
					return field;
				}
			}
			for (JavaClass implemented : type.interfaces) {
				Field constant = implemented.absent == null ? field(implemented, name) : null;
				if (constant != null) {
					return constant;
				}
			}
		}
		return null;
	}

	/** The type of the class's own field of a name, erased. */
	private @Nullable JavaType fieldType(String name) {
		for (Field field : this.declaration.fields) {
			if (field.name.equals(name)) {
				return erased(field.type);
			}
		}
		return null;
	}

	/**
	 * The class a name read as a value's qualifier names, where no local or field has the
	 * name.
	 */
	private @Nullable JavaClass className(Expression written) {
		String name = qualifier(written);
		if (name.isEmpty()) {
			return null;
		}
		int dot = name.indexOf('.');
		if (named(dot < 0 ? name : name.substring(0, dot)) != null) {
			return null;
		}
		for (Map<String, @Nullable JavaType> scope : this.scopes) {
			if (scope.containsKey(dot < 0 ? name : name.substring(0, dot))) {
				return null;
			}
		}
		return lookup(name, written.pos());
	}

	/** A name or a chain of selections as written, or the empty string. */
	private static String qualifier(Expression written) {
		return switch (written) {
			case JavaSyntax.Name name -> name.identifier();
			case JavaSyntax.Select select -> {
				String target = qualifier(select.target());
				yield target.isEmpty() ? "" : target + "." + select.name();
			}
			default -> "";
		};
	}

	// ---- types

	/**
	 * A type as written in the class's code, erased; {@code null} where it is not known.
	 */
	private @Nullable JavaType type(TypeName written) {
		JavaType type = switch (written.name()) {
			case "int" -> Primitive.INT;
			case "long" -> Primitive.LONG;
			case "double" -> Primitive.DOUBLE;
			case "boolean" -> Primitive.BOOLEAN;
			case "char" -> Primitive.CHAR;
			case "byte" -> Primitive.BYTE;
			case "short" -> Primitive.SHORT;
			case "float" -> Primitive.FLOAT;
			default -> {
				JavaSyntax.TypeParameter variable = this.typeVariables.get(written.name());
				if (variable != null) {
					yield variable.bounds().isEmpty() ? known(OBJECT) : type(variable.bounds().get(0));
				}
				for (JavaClass around = this.declaration; around != null; around = around.outer) {
					for (JavaType.TypeParameter parameter : around.typeParameters) {
						if (parameter.name.equals(written.name())) {
							yield erased(new Variable(parameter));
						}
					}
				}
				JavaClass named = lookup(written.name(), written.pos());
				yield named == null ? null : met(new ClassType(named, List.of()));
			}
		};
		for (int i = 0; type != null && i < written.dimensions(); i++) {
			type = new ArrayType(type);
		}
		return type;
	}

	private @Nullable JavaType known(String name) {
		JavaClass named = this.classes.known(name, null, this.unit);
		return named == null ? null : new ClassType(named, List.of());
	}

	/**
	 * The class a name written in the class's code means: among the classes known so far,
	 * or as a compiler reads it where the code is read again.
	 */
	private @Nullable JavaClass lookup(String name, int pos) {
		JavaClass found = this.resolving ? this.classes.resolved(name, pos, this.declaration, this.unit)
				: this.classes.known(name, this.declaration, this.unit);
		if (found != null && found.gone) {
			this.metGone = true;
		}
		return found;
	}

	/** A declared type as the verification has it: its erasure. */
	private static @Nullable JavaType erased(JavaType type) {
		return switch (type) {
			case ClassType named -> new ClassType(named.declaration(), List.of());
			case ArrayType array -> {
				JavaType element = erased(array.element());
				yield element == null ? null : new ArrayType(element);
			}
			case Variable variable ->
				variable.parameter().bounds.isEmpty() ? null : erased(variable.parameter().bounds.get(0));
			case Primitive primitive -> primitive;
			default -> null;
		};
	}

	/**
	 * The type of a member's value where it is read: its declared type, erased; none
	 * where the declared type is a type variable, which a compiler casts to where it is
	 * taken.
	 */
	private static @Nullable JavaType valueType(JavaType declared) {
		return declared instanceof Variable
				|| declared instanceof ArrayType array && array.element() instanceof Variable ? null : erased(declared);
	}

	// ---- loading

	/**
	 * What a value of one type taken as another loads (JVMS 4.10.1.2): nothing where the
	 * types are one, or where it is taken as {@code Object}; the target, and the value's
	 * class where the target is a class; arrays element by element.
	 */
	private void loads(JavaType from, JavaType to, int pos) {
		if (this.found != null) {
			return;
		}
		if (from instanceof ArrayType source && to instanceof ArrayType target) {
			loads(source.element(), target.element(), pos);
			return;
		}
		if (!(from instanceof ClassType source) || !(to instanceof ClassType target)) {
			return;
		}
		JavaClass value = source.declaration();
		JavaClass taken = target.declaration();
		if (value == taken || taken.name.equals(OBJECT)) {
			return;
		}
		if (taken.gone) {
			// loaded first, to tell an interface from a class
			fail(pos, taken);
			return;
		}
		if (taken.absent != null && taken.declaration == null || taken.isInterface) {
			return;
		}
		if (value.gone) {
			fail(pos, value);
		}
	}

	private void fail(int pos, JavaClass loaded) {
		if (this.found != null) {
			return;
		}
		LispReadException why = java.util.Objects.requireNonNull(loaded.absent);
		String reason = loaded.source != null ? "the class " + loaded.name + " cannot be read: " + why.getMessage()
				: why.reason().contains(loaded.name) ? why.reason()
						: "the class " + loaded.name + " cannot be read: " + why.reason();
		this.found = new JavaClasses.Missing(reason, SourceLocation.at(this.source.file(), pos, this.source.text()),
				JavaClasses.NO_CLASS, this.declaration.name);
	}

}
