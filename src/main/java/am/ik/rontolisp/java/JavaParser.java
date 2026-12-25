package am.ik.rontolisp.java;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.rontolisp.SourceLocation;
import am.ik.rontolisp.java.JavaSyntax.ArrayInitializer;
import am.ik.rontolisp.java.JavaSyntax.Assign;
import am.ik.rontolisp.java.JavaSyntax.Binary;
import am.ik.rontolisp.java.JavaSyntax.Block;
import am.ik.rontolisp.java.JavaSyntax.BooleanLiteral;
import am.ik.rontolisp.java.JavaSyntax.Break;
import am.ik.rontolisp.java.JavaSyntax.Call;
import am.ik.rontolisp.java.JavaSyntax.Cast;
import am.ik.rontolisp.java.JavaSyntax.Catch;
import am.ik.rontolisp.java.JavaSyntax.Close;
import am.ik.rontolisp.java.JavaSyntax.CharLiteral;
import am.ik.rontolisp.java.JavaSyntax.ClassDeclaration;
import am.ik.rontolisp.java.JavaSyntax.CompilationUnit;
import am.ik.rontolisp.java.JavaSyntax.Conditional;
import am.ik.rontolisp.java.JavaSyntax.ConstructorCall;
import am.ik.rontolisp.java.JavaSyntax.Continue;
import am.ik.rontolisp.java.JavaSyntax.Declarator;
import am.ik.rontolisp.java.JavaSyntax.DoWhile;
import am.ik.rontolisp.java.JavaSyntax.DoubleLiteral;
import am.ik.rontolisp.java.JavaSyntax.EnumConstant;
import am.ik.rontolisp.java.JavaSyntax.Empty;
import am.ik.rontolisp.java.JavaSyntax.Expression;
import am.ik.rontolisp.java.JavaSyntax.ExpressionStatement;
import am.ik.rontolisp.java.JavaSyntax.Field;
import am.ik.rontolisp.java.JavaSyntax.For;
import am.ik.rontolisp.java.JavaSyntax.ForEach;
import am.ik.rontolisp.java.JavaSyntax.If;
import am.ik.rontolisp.java.JavaSyntax.Import;
import am.ik.rontolisp.java.JavaSyntax.Index;
import am.ik.rontolisp.java.JavaSyntax.Initializer;
import am.ik.rontolisp.java.JavaSyntax.InstanceOf;
import am.ik.rontolisp.java.JavaSyntax.IntLiteral;
import am.ik.rontolisp.java.JavaSyntax.Labeled;
import am.ik.rontolisp.java.JavaSyntax.Lambda;
import am.ik.rontolisp.java.JavaSyntax.LocalClass;
import am.ik.rontolisp.java.JavaSyntax.LocalVariable;
import am.ik.rontolisp.java.JavaSyntax.Method;
import am.ik.rontolisp.java.JavaSyntax.Name;
import am.ik.rontolisp.java.JavaSyntax.New;
import am.ik.rontolisp.java.JavaSyntax.NewArray;
import am.ik.rontolisp.java.JavaSyntax.NullLiteral;
import am.ik.rontolisp.java.JavaSyntax.Pattern;
import am.ik.rontolisp.java.JavaSyntax.QualifiedThis;
import am.ik.rontolisp.java.JavaSyntax.RecordPattern;
import am.ik.rontolisp.java.JavaSyntax.Parameter;
import am.ik.rontolisp.java.JavaSyntax.Return;
import am.ik.rontolisp.java.JavaSyntax.Select;
import am.ik.rontolisp.java.JavaSyntax.Statement;
import am.ik.rontolisp.java.JavaSyntax.StringLiteral;
import am.ik.rontolisp.java.JavaSyntax.This;
import am.ik.rontolisp.java.JavaSyntax.Synchronized;
import am.ik.rontolisp.java.JavaSyntax.Throw;
import am.ik.rontolisp.java.JavaSyntax.Try;
import am.ik.rontolisp.java.JavaSyntax.TypeName;
import am.ik.rontolisp.java.JavaSyntax.Unary;
import am.ik.rontolisp.java.JavaSyntax.While;
import am.ik.rontolisp.java.JavaToken.Kind;
import am.ik.rontolisp.reader.LispReadException;
import org.jspecify.annotations.Nullable;

/**
 * Tokens to a syntax tree, by recursive descent over the grammar of the language
 * specification. A construct of the language the front end does not lower yet is refused
 * here BY NAME, at its position ({@link Unsupported}): nothing is read as something else.
 */
final class JavaParser {

	/** A construct of the language the subset does not have yet. */
	static final class Unsupported extends LispReadException {

		private static final long serialVersionUID = 1L;

		Unsupported(String what, SourceLocation at) {
			super(what + " is not supported by the experimental Java subset yet", at);
		}

	}

	/**
	 * What a guess of a look-ahead throws where it fails ({@link #speculating}): the
	 * look-ahead answers no and reads nothing of it, so it carries no position -- a scan
	 * of the source up to the token -- and no stack trace.
	 */
	private static final class GuessFailed extends LispReadException {

		private static final long serialVersionUID = 1L;

		GuessFailed() {
			super("a guess of the parser failed");
		}

		@Override
		public synchronized Throwable fillInStackTrace() {
			return this;
		}

	}

	private static final LispReadException GUESS_FAILED = new GuessFailed();

	private static final Set<String> RESERVED = Set.of("abstract", "assert", "boolean", "break", "byte", "case",
			"catch", "char", "class", "const", "continue", "default", "do", "double", "else", "enum", "extends",
			"final", "finally", "float", "for", "goto", "if", "implements", "import", "instanceof", "int", "interface",
			"long", "native", "new", "package", "private", "protected", "public", "return", "short", "static",
			"strictfp", "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void",
			"volatile", "while", "true", "false", "null", "_");

	private static final Set<String> PRIMITIVES = Set.of("boolean", "byte", "char", "short", "int", "long", "float",
			"double");

	private static final Set<String> MODIFIERS = Set.of("public", "protected", "private", "static", "final", "abstract",
			"synchronized", "volatile", "transient");

	private static final Set<String> REFUSED_MODIFIERS = Set.of("strictfp");

	private static final List<List<String>> LEVELS = List.of(List.of("||"), List.of("&&"), List.of("|"), List.of("^"),
			List.of("&"), List.of("==", "!="), List.of("<", ">", "<=", ">=", "instanceof"), List.of("<<", ">>", ">>>"),
			List.of("+", "-"), List.of("*", "/", "%"));

	private static final Set<String> ASSIGNMENTS = Set.of("=", "+=", "-=", "*=", "/=", "%=", "&=", "|=", "^=", "<<=",
			">>=", ">>>=");

	/** Where the files of the library's Java source are found, and how each is named. */
	static final String LIBRARY = "library/";

	private static final BigInteger INT_LIMIT = BigInteger.ONE.shiftLeft(31);

	private static final BigInteger LONG_LIMIT = BigInteger.ONE.shiftLeft(63);

	private final String source;

	private final @Nullable String file;

	private final List<JavaToken> tokens;

	private int p;

	/**
	 * How many look-aheads that answer no where the grammar does not fit are running: a
	 * syntax error inside one is {@link #GUESS_FAILED}, never read.
	 */
	private int speculating;

	/** How many tokens the operator {@link #operator} last answered spans. */
	private int operatorWidth;

	/**
	 * Where an annotation {@code @SuppressWarnings} naming {@code "unchecked"} starts.
	 */
	private final java.util.TreeSet<Integer> suppressing = new java.util.TreeSet<>();

	/** The declarations such an annotation is on. */
	private final List<JavaSyntax.Span> unchecked = new ArrayList<>();

	/**
	 * The method a compiler makes of each lambda body, and of each method reference it
	 * makes one of, by where it stands: the class body and the member it is in. Kept by
	 * position, so that a reading undone and done again counts it once.
	 */
	private final Map<Integer, Frame> lambdaFrames = new java.util.HashMap<>();

	/**
	 * The class body being read: the bodies are counted from 1, a compact file's is 0.
	 */
	private int classBody;

	private int classBodies;

	/**
	 * What the methods a compiler makes of the lambdas of the member being read are named
	 * after: the method's name, {@code new} for a constructor and an instance's
	 * initializer, {@code static} for the class's.
	 */
	private String memberFrame = "static";

	/** A class body and a member, which a lambda's method is counted in. */
	private record Frame(int body, String member) {
	}

	private JavaParser(String source, @Nullable String file) {
		this.source = source;
		this.file = file;
		this.tokens = JavaLexer.lex(source, file);
	}

	/**
	 * Parses a source file.
	 * @param source the text
	 * @param file the origin file, or {@code null}
	 * @param implicitName the name of the class a compact source file declares
	 * @return the tree
	 * @throws LispReadException on a syntax error or a construct the subset does not have
	 * yet, at its position
	 */
	static CompilationUnit parse(String source, @Nullable String file, String implicitName) {
		return new JavaParser(source, file).unit(implicitName);
	}

	/**
	 * The trees of the files a table of classes parsed, handed to the one made in its
	 * stead where the program is lowered from the start ({@code JavaLowering.lowered}): a
	 * tree is never written once made. Each parse of a file gets a tree of its own, as
	 * parsing it again gives -- what a table knows of a tree it knows by its identity.
	 */
	static final class Trees {

		private record Parsed(String source, @Nullable String file, String implicitName) {
		}

		private Map<Parsed, Deque<CompilationUnit>> before = Map.of();

		private Map<Parsed, Deque<CompilationUnit>> made = new HashMap<>();

		/** {@link JavaParser#parse}, of a tree the table before left where it has one. */
		CompilationUnit parse(String source, @Nullable String file, String implicitName) {
			Parsed asked = new Parsed(source, file, implicitName);
			Deque<CompilationUnit> left = this.before.get(asked);
			CompilationUnit tree = left == null ? null : left.poll();
			if (tree == null) {
				tree = JavaParser.parse(source, file, implicitName);
			}
			this.made.computeIfAbsent(asked, key -> new ArrayDeque<>(1)).add(tree);
			return tree;
		}

		/** Starts over: the trees made so far are the ones the next table asks for. */
		void again() {
			this.before = this.made;
			this.made = new HashMap<>();
		}

	}

	/**
	 * Whether a source declares a class of a name at its top level: a {@code class},
	 * {@code interface}, {@code enum} or {@code record} followed by the name outside
	 * every brace.
	 * @param source the text
	 * @param name a simple name
	 * @return whether it declares the class; {@code false} when the text is no Java the
	 * lexer reads
	 */
	static boolean declaresTopLevel(String source, String name) {
		List<JavaToken> tokens;
		try {
			tokens = JavaLexer.lex(source, null);
		}
		catch (LispReadException ex) {
			return false;
		}
		int depth = 0;
		for (int i = 0; i + 1 < tokens.size(); i++) {
			JavaToken token = tokens.get(i);
			if (token.is("{")) {
				depth++;
			}
			else if (token.is("}")) {
				depth--;
			}
			else if (depth == 0 && token.kind() == JavaToken.Kind.IDENTIFIER && TYPE_KEYWORDS.contains(token.text())
					&& tokens.get(i + 1).kind() == JavaToken.Kind.IDENTIFIER && tokens.get(i + 1).text().equals(name)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The names a source's text spells after a {@code class}, {@code interface},
	 * {@code enum} or {@code record} and white space, read off its characters without
	 * lexing it: every class it declares, nested or not, and what a comment or a string
	 * spells so -- a superset {@link #declaresTopLevel} decides on.
	 * @param source the text
	 * @return the names
	 */
	static Set<String> declaredNames(String source) {
		Set<String> names = new java.util.HashSet<>();
		int n = source.length();
		// a search for each keyword: the text is long, and most of it is no keyword
		for (String keyword : TYPE_KEYWORDS) {
			for (int at = source.indexOf(keyword); at >= 0; at = source.indexOf(keyword, at + keyword.length())) {
				int name = at + keyword.length();
				if (at > 0 && Character.isJavaIdentifierPart(source.charAt(at - 1))) {
					continue;
				}
				int after = name;
				while (name < n && Character.isWhitespace(source.charAt(name))) {
					name++;
				}
				if (name == after || name == n || !Character.isJavaIdentifierStart(source.charAt(name))) {
					continue;
				}
				int end = name;
				while (end < n && Character.isJavaIdentifierPart(source.charAt(end))) {
					end++;
				}
				names.add(source.substring(name, end));
			}
		}
		return names;
	}

	private static final List<String> TYPE_KEYWORDS = List.of("class", "interface", "enum", "record");

	/**
	 * Parses members the front end writes for a class itself -- a record's
	 * {@code equals}, an enum's {@code values()} --, every node at one position of the
	 * program.
	 * @param text the members, in the subset
	 * @param className the class they belong to
	 * @param kind what the class is
	 * @param pos the position every node gets
	 * @return the methods
	 */
	static List<Method> synthetic(String text, String className, JavaSyntax.Kind kind, int pos) {
		JavaParser parser = new JavaParser(text, null);
		parser.tokens.replaceAll(token -> new JavaToken(token.kind(), token.text(), token.integer(), token.decimal(),
				token.number(), pos));
		Body body = new Body();
		while (parser.current().kind() != Kind.END) {
			parser.member(className, kind, body);
		}
		return body.methods;
	}

	// ---- tokens

	private JavaToken current() {
		return this.tokens.get(this.p);
	}

	private JavaToken peek(int ahead) {
		return this.tokens.get(Math.min(this.p + ahead, this.tokens.size() - 1));
	}

	private boolean at(String spelling) {
		return current().is(spelling);
	}

	private boolean peekIs(int ahead, String spelling) {
		return peek(ahead).is(spelling);
	}

	private boolean eat(String spelling) {
		if (at(spelling)) {
			this.p++;
			return true;
		}
		return false;
	}

	private JavaToken expect(String spelling) {
		if (!at(spelling)) {
			throw this.speculating > 0 ? GUESS_FAILED
					: error("expected '" + spelling + "' but found " + current().shown());
		}
		return this.tokens.get(this.p++);
	}

	private boolean atIdentifier() {
		return current().kind() == Kind.IDENTIFIER && !RESERVED.contains(current().text());
	}

	private String identifier() {
		if (current().kind() == Kind.IDENTIFIER && current().text().equals("_")) {
			throw error("the unnamed _ is allowed only where a local, a parameter of a lambda or of a catch,"
					+ " or a pattern is declared");
		}
		if (!atIdentifier()) {
			throw this.speculating > 0 ? GUESS_FAILED : error("expected an identifier but found " + current().shown());
		}
		return this.tokens.get(this.p++).text();
	}

	private SourceLocation location(int offset) {
		return SourceLocation.at(this.file, offset, this.source);
	}

	private LispReadException error(String message) {
		if (this.speculating > 0) {
			return GUESS_FAILED;
		}
		return new LispReadException(message, location(current().offset()), current().kind() == Kind.END);
	}

	private Unsupported unsupported(String what) {
		return unsupported(what, current().offset());
	}

	private Unsupported unsupported(String what, int offset) {
		return new Unsupported(what, location(offset));
	}

	// ---- declarations

	/** The members of a type's body, as they are read. */
	private static final class Body {

		final List<EnumConstant> constants = new ArrayList<>();

		final List<Field> fields = new ArrayList<>();

		final List<Method> methods = new ArrayList<>();

		final List<Initializer> initializers = new ArrayList<>();

		final List<ClassDeclaration> nested = new ArrayList<>();

	}

	private CompilationUnit unit(String implicitName) {
		String packageName = null;
		List<Import> imports = new ArrayList<>();
		List<ClassDeclaration> classes = new ArrayList<>();
		Body implicit = new Body();
		int implicitAt = -1;
		List<JavaSyntax.Annotation> packageAnnotations = List.of();
		while (current().kind() != Kind.END) {
			if (eat(";")) {
				continue;
			}
			int start = this.p;
			int annotated = current().offset();
			annotations();
			if (at("package") && classes.isEmpty() && imports.isEmpty()) {
				packageAnnotations = outermost(annotated, current().offset());
				sites(packageAnnotations, "PACKAGE", null);
				this.p++;
				packageName = qualifiedName();
				expect(";");
				continue;
			}
			if (at("import")) {
				imports.add(importDeclaration());
				continue;
			}
			this.p = start;
			int from = current().offset();
			Set<String> modifiers = modifiers();
			if (atTypeDeclaration()) {
				int head = current().offset();
				classes.add(typeDeclaration(modifiers));
				suppressed(from, head);
				continue;
			}
			// a member at the top level: a compact source file
			this.p = start;
			if (implicitAt < 0) {
				implicitAt = current().offset();
			}
			member(implicitName, JavaSyntax.Kind.CLASS, implicit);
		}
		if (implicitAt >= 0) {
			if (packageName != null) {
				throw new LispReadException("a compact source file has no package declaration", location(implicitAt));
			}
			if (!implicit.initializers.isEmpty()) {
				throw new LispReadException("an initializer block is not allowed at the top level of a file",
						location(implicit.initializers.get(0).pos()));
			}
			// the types declared beside the members are the implicit class's member types
			ClassDeclaration declared = new ClassDeclaration(implicitAt, Set.of("final"), JavaSyntax.Kind.CLASS,
					implicitName, null, List.of(), List.of(), List.of(), List.of(), implicit.fields, implicit.methods,
					List.of(), List.copyOf(classes), true);
			return new CompilationUnit(null, imports, List.of(declared), List.copyOf(this.unchecked), annotated(),
					Map.copyOf(this.elementDefaults), Map.copyOf(this.declarationAnnotations), lambdaNames(),
					Map.copyOf(this.receivers), List.of(), Map.copyOf(this.typeAnnotations),
					Map.copyOf(this.annotationSites));
		}
		return new CompilationUnit(packageName, imports, classes, List.copyOf(this.unchecked), annotated(),
				Map.copyOf(this.elementDefaults), Map.copyOf(this.declarationAnnotations), lambdaNames(),
				Map.copyOf(this.receivers), packageAnnotations, Map.copyOf(this.typeAnnotations),
				Map.copyOf(this.annotationSites));
	}

	/** What a top-level item of a session's buffer is. */
	enum SnippetKind {

		IMPORT, TYPE, METHOD, VARIABLE, STATEMENT, EXPRESSION

	}

	/**
	 * A top-level item of a session's buffer.
	 *
	 * @param kind what it is
	 * @param key what a later item replacing it has the same of: a class's name, a
	 * method's name and erased parameters, a variable's name, an import's text
	 * @param start where its text starts
	 * @param end where its text ends
	 * @param type a variable's type as written, {@code var} when it is inferred
	 * @param variable the variable it declares, {@code null} for none
	 * @param step the method of the session's class it runs as, {@code null} for none
	 */
	record Snippet(SnippetKind kind, String key, int start, int end, @Nullable String type, @Nullable String variable,
			@Nullable String step) {
	}

	/**
	 * A session's text, read: the buffer, then the declarations the earlier buffers left.
	 *
	 * @param unit the program: the session's class, holding its variables, methods and
	 * the buffer's steps, then the classes
	 * @param snippets the buffer's items, in order
	 * @param echoes the number the last generated variable has
	 */
	record SessionTree(CompilationUnit unit, List<Snippet> snippets, int echoes) {
	}

	/**
	 * Parses a session's text: below {@code boundary} a buffer, whose top level may hold
	 * statements and expressions; above it the declarations of the earlier buffers. A
	 * variable is a static field of the session's class, set by its step; a method is
	 * static; a type is a top-level class.
	 * @param text the text
	 * @param boundary where the buffer ends
	 * @param className the session's class
	 * @param echoes the number of the last generated variable ({@code $1}, ...) so far
	 * @return the tree
	 */
	static SessionTree session(String text, int boundary, String className, int echoes) {
		return new JavaParser(text, null).sessionUnit(boundary, className, echoes);
	}

	private SessionTree sessionUnit(int boundary, String className, int echoes) {
		List<Import> imports = new ArrayList<>();
		List<ClassDeclaration> classes = new ArrayList<>();
		List<Snippet> snippets = new ArrayList<>();
		List<Field> fields = new ArrayList<>();
		List<Method> steps = new ArrayList<>();
		Body members = new Body();
		int echo = echoes;
		while (current().kind() != Kind.END) {
			if (eat(";")) {
				continue;
			}
			boolean buffer = current().offset() < boundary;
			int start = current().offset();
			if (at("package")) {
				throw error("a session has no package declaration");
			}
			if (at("import")) {
				Import imported = importDeclaration();
				imports.add(imported);
				String key = "import " + (imported.isStatic() ? "static " : "") + imported.name()
						+ (imported.onDemand() ? ".*" : "");
				snippets.add(new Snippet(SnippetKind.IMPORT, key, start, end(), null, null, null));
				continue;
			}
			if (atLocalClass()) {
				ClassDeclaration declared = typeDeclaration(modifiers());
				classes.add(declared);
				snippets.add(new Snippet(SnippetKind.TYPE, "type " + declared.name(), start, end(), null, null, null));
				continue;
			}
			if (atMethod()) {
				member(className, JavaSyntax.Kind.CLASS, members);
				Method method = members.methods.removeLast();
				Set<String> modifiers = new LinkedHashSet<>(method.modifiers());
				modifiers.add("static");
				members.methods.add(new Method(method.pos(), modifiers, method.returnType(), method.name(),
						method.parameters(), method.body(), false, method.typeParameters(), method.thrown()));
				StringBuilder key = new StringBuilder("method ").append(method.name()).append('(');
				for (Parameter parameter : method.parameters()) {
					TypeName type = Objects.requireNonNull(parameter.type());
					key.append(type.name()).append("[]".repeat(type.dimensions())).append(',');
				}
				snippets
					.add(new Snippet(SnippetKind.METHOD, key.append(')').toString(), start, end(), null, null, null));
				continue;
			}
			if (atDeclaration()) {
				finalModifier();
				int typeAt = current().offset();
				List<LocalVariable> variables = localVariables();
				expect(";");
				String written = this.source.substring(typeAt, variables.get(0).declarators().get(0).pos()).strip();
				int bracketed = (int) written.chars().filter(c -> c == '[').count();
				for (LocalVariable variable : variables) {
					String type = written + "[]".repeat(Math.max(0, variable.type().dimensions() - bracketed));
					for (Declarator declarator : variable.declarators()) {
						fields.add(new Field(declarator.pos(), Set.of("static"), variable.type(), declarator.name(),
								null));
						String step = null;
						if (buffer) {
							step = "$step" + (steps.size() + 1);
							steps.add(echoStep(step, new JavaSyntax.Echo(declarator.pos(), declarator.name(),
									declarator.name(), declarator.initializer())));
						}
						snippets.add(new Snippet(SnippetKind.VARIABLE, "var " + declarator.name(), start, end(), type,
								declarator.name(), step));
					}
				}
				continue;
			}
			if (!buffer) {
				throw error("expected a declaration but found " + current().shown());
			}
			List<Statement> out = new ArrayList<>();
			statement(out);
			String step = "$step" + (steps.size() + 1);
			if (out.size() == 1 && out.get(0) instanceof ExpressionStatement statement) {
				Expression value = statement.expression();
				if (value instanceof JavaSyntax.Assign assign && assign.operator().equals("=")
						&& assign.target() instanceof JavaSyntax.Name name) {
					steps.add(echoStep(step, new JavaSyntax.Echo(value.pos(), name.identifier(), null, value)));
					snippets.add(new Snippet(SnippetKind.EXPRESSION, "", start, end(), null, null, step));
				}
				else {
					String generated = "$" + (++echo);
					fields.add(new Field(value.pos(), Set.of("static"),
							new TypeName(value.pos(), "var", List.of(), false, 0), generated, null));
					steps.add(echoStep(step, new JavaSyntax.Echo(value.pos(), generated, generated, value)));
					snippets.add(new Snippet(SnippetKind.EXPRESSION, "var " + generated, start, end(), "var", generated,
							step));
				}
				continue;
			}
			Block body = out.size() == 1 && out.get(0) instanceof Block block ? block
					: new Block(start, List.copyOf(out));
			steps.add(new Method(start, Set.of("static"), new TypeName(start, "void", List.of(), false, 0), step,
					List.of(), body));
			snippets.add(new Snippet(SnippetKind.STATEMENT, "", start, end(), null, null, step));
		}
		// the steps first: a step infers the type of the variable it declares before a
		// later one reads it
		List<Method> methods = new ArrayList<>(steps);
		methods.addAll(members.methods);
		ClassDeclaration session = new ClassDeclaration(0, Set.of("final"), JavaSyntax.Kind.CLASS, className, null,
				List.of(), List.of(), List.of(), List.of(), fields, methods, List.of(), List.of(), true);
		List<ClassDeclaration> all = new ArrayList<>(List.of(session));
		all.addAll(classes);
		return new SessionTree(new CompilationUnit(null, imports, all, List.copyOf(this.unchecked), annotated(),
				Map.copyOf(this.elementDefaults), Map.copyOf(this.declarationAnnotations), lambdaNames(),
				Map.copyOf(this.receivers), List.of(), Map.copyOf(this.typeAnnotations),
				Map.copyOf(this.annotationSites)), snippets, echo);
	}

	/** Where the item read last ends: where the next token starts. */
	private int end() {
		return current().offset();
	}

	private static Method echoStep(String name, JavaSyntax.Echo echo) {
		return new Method(echo.pos(), Set.of("static"), new TypeName(echo.pos(), "String", List.of(), false, 0), name,
				List.of(), new Block(echo.pos(), List.of(new JavaSyntax.Return(echo.pos(), echo))));
	}

	/** Whether a method is declared here; the position is left as it was. */
	private boolean atMethod() {
		int save = this.p;
		this.speculating++;
		try {
			modifiers();
			typeParameters();
			if (!eat("void")) {
				typeName();
			}
			return atIdentifier() && peekIs(1, "(");
		}
		catch (Unsupported ex) {
			throw ex;
		}
		catch (LispReadException ex) {
			return false;
		}
		finally {
			this.p = save;
			this.speculating--;
		}
	}

	private Import importDeclaration() {
		int pos = expect("import").offset();
		boolean isStatic = eat("static");
		if (!isStatic && at("module") && peek(1).kind() == Kind.IDENTIFIER) {
			this.p++;
			String module = qualifiedName();
			expect(";");
			return new Import(pos, module, false, true, false);
		}
		StringBuilder name = new StringBuilder(identifier());
		boolean onDemand = false;
		while (eat(".")) {
			if (eat("*")) {
				onDemand = true;
				break;
			}
			name.append('.').append(identifier());
		}
		expect(";");
		return new Import(pos, name.toString(), onDemand, false, isStatic);
	}

	private String qualifiedName() {
		StringBuilder name = new StringBuilder(identifier());
		while (eat(".")) {
			name.append('.').append(identifier());
		}
		return name.toString();
	}

	/**
	 * The annotations read, by where each starts: the class table says whether each names
	 * an annotation type the file can see ({@code JavaClasses.declare}). By position,
	 * since a probe looking ahead reads one twice.
	 */
	private final java.util.TreeMap<Integer, JavaSyntax.Annotation> annotated = new java.util.TreeMap<>();

	private List<JavaSyntax.Annotation> annotated() {
		return List.copyOf(this.annotated.values());
	}

	/** Notes a lambda body a compiler makes a method of, by where it starts. */
	private void lambdaMethod(int pos) {
		this.lambdaFrames.put(pos, new Frame(this.classBody, this.memberFrame));
	}

	/**
	 * The names of the methods a compiler makes of the lambdas, by each lambda's
	 * position: {@code lambda$<member>$<n>}, counted from 0 over a class body's member of
	 * one name in the order they are written (measured on JDK 25's javac).
	 */
	private Map<Integer, String> lambdaNames() {
		Map<Frame, List<Integer>> counted = new java.util.HashMap<>();
		this.lambdaFrames.forEach((pos, frame) -> counted.computeIfAbsent(frame, key -> new ArrayList<>()).add(pos));
		Map<Integer, String> names = new java.util.HashMap<>();
		counted.forEach((frame, positions) -> {
			positions.sort(null);
			for (int i = 0; i < positions.size(); i++) {
				names.put(positions.get(i), "lambda$" + frame.member() + "$" + i);
			}
		});
		return Map.copyOf(names);
	}

	/** Where the annotations the modifiers last read hold start. */
	private List<Integer> modifierAnnotations = List.of();

	/** The default of each element of an annotation type, by the element's position. */
	private final Map<Integer, JavaSyntax.ElementValue> elementDefaults = new java.util.HashMap<>();

	/**
	 * The annotations of each method, field and parameter that has some, by the position
	 * of the declaration's name: what a tool run over the file reads, as
	 * {@code rontolisp test} reads a test's.
	 */
	private final Map<Integer, List<JavaSyntax.Annotation>> declarationAnnotations = new java.util.HashMap<>();

	/**
	 * The receiver parameter of each method and constructor declaring one, by its name's
	 * position.
	 */
	private final Map<Integer, JavaSyntax.Receiver> receivers = new java.util.HashMap<>();

	/** The receiver parameter of the parameter list read last, or {@code null}. */
	private JavaSyntax.@Nullable Receiver receiver;

	/**
	 * The annotations written from one place of the file to another, without the ones
	 * written inside them.
	 */
	private List<JavaSyntax.Annotation> outermost(int from, int to) {
		List<JavaSyntax.Annotation> found = new ArrayList<>();
		for (JavaSyntax.Annotation read : this.annotated.subMap(from, to).values()) {
			if (found.isEmpty() || !within(found.get(found.size() - 1).pos(), read.pos())) {
				found.add(read);
			}
		}
		return found;
	}

	/**
	 * Reads annotations. What a compiler checks of {@code @Override} and
	 * {@code @FunctionalInterface} rides in the modifiers of a declaration, which carry
	 * those as {@code @Override} and {@code @FunctionalInterface}; a type declaration
	 * keeps its own for a program that reads them where it runs; any other is dropped.
	 * @return the names of the annotations read, one of {@code java.lang} by its simple
	 * name
	 */
	private List<String> annotations() {
		List<String> names = new ArrayList<>();
		for (JavaSyntax.Annotation read : annotationList()) {
			String name = read.name();
			names.add(name.startsWith("java.lang.") ? name.substring("java.lang.".length()) : name);
		}
		return names;
	}

	/** Reads annotations: the ones read, in the order written. */
	private List<JavaSyntax.Annotation> annotationList() {
		List<JavaSyntax.Annotation> read = new ArrayList<>();
		while (at("@") && !peekIs(1, "interface")) {
			read.add(annotation());
		}
		return read;
	}

	/**
	 * The annotations written inside each type that has some, by the type's position:
	 * what a type annotation stands on ({@link JavaSyntax.TypeAnnotations}).
	 */
	private final Map<Integer, JavaSyntax.TypeAnnotations> typeAnnotations = new java.util.HashMap<>();

	/** The declaration each annotation written on one stands on, by its position. */
	private final Map<Integer, JavaSyntax.AnnotationSite> annotationSites = new java.util.HashMap<>();

	/** Notes the declaration annotations stand on. */
	private void sites(List<JavaSyntax.Annotation> written, String kind, @Nullable TypeName type) {
		for (JavaSyntax.Annotation annotation : written) {
			this.annotationSites.put(annotation.pos(), new JavaSyntax.AnnotationSite(kind, type));
		}
	}

	/** Reads one annotation: its name and what is written for its elements. */
	private JavaSyntax.Annotation annotation() {
		int pos = current().offset();
		this.p++;
		String name = qualifiedName();
		boolean suppresses = name.equals("SuppressWarnings") || name.equals("java.lang.SuppressWarnings");
		List<JavaSyntax.ElementPair> pairs = new ArrayList<>();
		if (eat("(")) {
			while (!eat(")")) {
				String element = "value";
				if (current().kind() == Kind.IDENTIFIER && peekIs(1, "=")) {
					element = current().text();
					this.p += 2;
				}
				pairs.add(new JavaSyntax.ElementPair(element, elementValue(suppresses ? pos : -1)));
				if (!at(")")) {
					expect(",");
				}
			}
		}
		JavaSyntax.Annotation read = new JavaSyntax.Annotation(pos, name, List.copyOf(pairs));
		this.annotated.put(pos, read);
		return read;
	}

	/**
	 * The value written for an element: an annotation, the values between braces, or an
	 * expression, which is kept as the stretch of the file it is.
	 * @param suppressing where the {@code @SuppressWarnings} the value is of starts, or
	 * -1
	 */
	private JavaSyntax.ElementValue elementValue(int suppressing) {
		if (at("@")) {
			return annotation();
		}
		if (eat("{")) {
			List<JavaSyntax.ElementValue> values = new ArrayList<>();
			while (!eat("}")) {
				values.add(elementValue(suppressing));
				if (!at("}")) {
					expect(",");
				}
			}
			return new JavaSyntax.ElementArray(List.copyOf(values));
		}
		int from = current().offset();
		int depth = 0;
		while (depth > 0 || !(at(",") || at(")") || at("}") || at(";"))) {
			if (current().kind() == Kind.END) {
				throw error("unterminated annotation");
			}
			if (at("(") || at("{") || at("[")) {
				depth++;
			}
			else if (at(")") || at("}") || at("]")) {
				depth--;
			}
			else if (suppressing >= 0 && current().kind() == Kind.STRING && current().text().equals("unchecked")) {
				this.suppressing.add(suppressing);
			}
			this.p++;
		}
		if (from == current().offset()) {
			throw error("expected a value but found " + current().shown());
		}
		return new JavaSyntax.ElementText(from, current().offset());
	}

	/**
	 * Records a declaration that suppresses the unchecked warnings: one whose modifiers,
	 * from {@code from} to {@code head}, hold such an annotation; it ends here.
	 */
	private void suppressed(int from, int head) {
		if (!this.suppressing.subSet(from, head).isEmpty()) {
			this.unchecked.add(new JavaSyntax.Span(from, current().offset()));
		}
	}

	/** Whether a token can follow the contextual modifier {@code sealed}. */
	private boolean startsDeclaration(JavaToken token) {
		return token.kind() == Kind.IDENTIFIER && (MODIFIERS.contains(token.text()) || token.text().equals("class")
				|| token.text().equals("interface") || token.text().equals("sealed") || token.text().equals("non"));
	}

	private Set<String> modifiers() {
		Set<String> modifiers = new LinkedHashSet<>();
		List<Integer> annotations = new ArrayList<>();
		this.modifierAnnotations = annotations;
		while (true) {
			int from = current().offset();
			for (String annotation : annotations()) {
				modifiers.add("@" + annotation);
			}
			// the annotations read, and not the ones written inside them
			for (JavaSyntax.Annotation read : this.annotated.subMap(from, current().offset()).values()) {
				if (annotations.isEmpty() || !within(annotations.get(annotations.size() - 1), read.pos())) {
					annotations.add(read.pos());
				}
			}
			JavaToken token = current();
			if (token.kind() != Kind.IDENTIFIER) {
				return modifiers;
			}
			if (token.text().equals("default") ? !peekIs(1, ":") && !peekIs(1, "->")
					: MODIFIERS.contains(token.text())) {
				modifiers.add(token.text());
				this.p++;
			}
			else if (token.text().equals("sealed") && startsDeclaration(peek(1))) {
				modifiers.add("sealed");
				this.p++;
			}
			else if (token.text().equals("non") && peekIs(1, "-") && peekIs(2, "sealed")) {
				modifiers.add("non-sealed");
				this.p += 3;
			}
			else if (token.text().equals("native")) {
				// a member of the library's own source that is a form, not Java; of a
				// program, a Common Lisp function
				modifiers.add("native");
				this.p++;
			}
			else if (REFUSED_MODIFIERS.contains(token.text())) {
				throw unsupported("the modifier " + token.text());
			}
			else {
				return modifiers;
			}
		}
	}

	/**
	 * Refuses the modifiers a declaration of this kind does not take, as a compiler does.
	 */
	private void allowed(Set<String> modifiers, int pos, String... refused) {
		for (String modifier : refused) {
			if (modifiers.contains(modifier)) {
				throw new LispReadException("modifier " + modifier + " not allowed here", location(pos));
			}
		}
	}

	private boolean atTypeDeclaration() {
		if (at("class") || at("interface") || at("enum") || at("@")) {
			return true;
		}
		return at("record") && peek(1).kind() == Kind.IDENTIFIER && (peekIs(2, "(") || peekIs(2, "<"));
	}

	/** Whether an annotation is written inside the one starting at {@code outer}. */
	private boolean within(int outer, int pos) {
		return pos > outer && contains(this.annotated.get(outer), pos);
	}

	private static boolean contains(JavaSyntax.@Nullable ElementValue value, int pos) {
		return switch (value) {
			case JavaSyntax.Annotation annotation ->
				annotation.pos() == pos || annotation.pairs().stream().anyMatch(pair -> contains(pair.value(), pos));
			case JavaSyntax.ElementArray array -> array.values().stream().anyMatch(each -> contains(each, pos));
			case null, default -> false;
		};
	}

	private ClassDeclaration typeDeclaration(Set<String> modifiers) {
		List<JavaSyntax.Annotation> annotations = new ArrayList<>();
		for (int at : this.modifierAnnotations) {
			annotations.add(Objects.requireNonNull(this.annotated.get(at)));
		}
		boolean annotation = eat("@");
		if (annotation) {
			// an annotation type is an interface whose methods are its elements
			modifiers.add(JavaSyntax.ANNOTATION_TYPE);
		}
		sites(annotations, annotation ? "ANNOTATION_TYPE" : "TYPE", null);
		JavaSyntax.Kind kind = at("enum") ? JavaSyntax.Kind.ENUM : at("record") ? JavaSyntax.Kind.RECORD
				: at("interface") ? JavaSyntax.Kind.INTERFACE : JavaSyntax.Kind.CLASS;
		this.p++;
		int pos = current().offset();
		allowed(modifiers, pos, "synchronized", "volatile", "transient");
		String name = identifier();
		List<JavaSyntax.TypeParameter> typeParameters = typeParameters();
		if (kind == JavaSyntax.Kind.ENUM && !typeParameters.isEmpty()) {
			throw new LispReadException("an enum declares no type parameter", location(typeParameters.get(0).pos()));
		}
		List<Parameter> components = kind == JavaSyntax.Kind.RECORD ? parameters(false) : List.of();
		TypeName superclass = null;
		List<TypeName> interfaces = new ArrayList<>();
		List<TypeName> permits = new ArrayList<>();
		if (at("extends")) {
			if (kind == JavaSyntax.Kind.ENUM || kind == JavaSyntax.Kind.RECORD) {
				throw error("no extends clause allowed here");
			}
			this.p++;
			if (kind == JavaSyntax.Kind.INTERFACE) {
				do {
					interfaces.add(supertype());
				}
				while (eat(","));
			}
			else {
				superclass = supertype();
			}
		}
		if (eat("implements")) {
			if (kind == JavaSyntax.Kind.INTERFACE) {
				throw error("an interface extends its interfaces");
			}
			do {
				interfaces.add(supertype());
			}
			while (eat(","));
		}
		if (eat("permits")) {
			do {
				permits.add(supertype());
			}
			while (eat(","));
		}
		boolean around = this.inAnnotationType;
		this.inAnnotationType = annotation;
		Body body;
		try {
			body = body(name, kind);
		}
		finally {
			this.inAnnotationType = around;
		}
		return new ClassDeclaration(pos, modifiers, kind, name, superclass, interfaces, permits, components,
				body.constants, body.fields, body.methods, body.initializers, body.nested, false, typeParameters,
				List.copyOf(annotations));
	}

	/**
	 * Whether the body being read is an annotation type's: an element may have a default.
	 */
	private boolean inAnnotationType;

	/** The type parameters a declaration starts with, {@code <T extends A & B, U>}. */
	private List<JavaSyntax.TypeParameter> typeParameters() {
		if (!eat("<")) {
			return List.of();
		}
		List<JavaSyntax.TypeParameter> parameters = new ArrayList<>();
		do {
			List<JavaSyntax.Annotation> written = annotationList();
			int pos = current().offset();
			sites(written, "TYPE_PARAMETER", null);
			if (!written.isEmpty()) {
				this.declarationAnnotations.put(pos, List.copyOf(written));
			}
			String name = identifier();
			List<TypeName> bounds = new ArrayList<>();
			if (eat("extends")) {
				do {
					bounds.add(typeName());
				}
				while (eat("&"));
			}
			parameters.add(new JavaSyntax.TypeParameter(pos, name, bounds));
		}
		while (eat(","));
		expect(">");
		return parameters;
	}

	/** A type's body, from its opening brace to its closing one. */
	private Body body(String name, JavaSyntax.Kind kind) {
		expect("{");
		int aroundBody = this.classBody;
		String aroundMember = this.memberFrame;
		this.classBody = ++this.classBodies;
		this.memberFrame = "static";
		try {
			return members(name, kind);
		}
		finally {
			this.classBody = aroundBody;
			this.memberFrame = aroundMember;
		}
	}

	private Body members(String name, JavaSyntax.Kind kind) {
		Body body = new Body();
		if (kind == JavaSyntax.Kind.ENUM) {
			while (!at(";") && !at("}")) {
				int from = current().offset();
				annotations();
				int pos = current().offset();
				List<JavaSyntax.Annotation> written = outermost(from, pos);
				if (!written.isEmpty()) {
					this.declarationAnnotations.put(pos, written);
				}
				sites(written, "ENUM_CONSTANT", null);
				String constant = identifier();
				List<Expression> arguments = at("(") ? arguments() : List.of();
				ClassDeclaration constantBody = null;
				if (at("{")) {
					Body members = body("", JavaSyntax.Kind.CLASS);
					constantBody = new ClassDeclaration(pos, Set.of(), JavaSyntax.Kind.CLASS, "", null, List.of(),
							List.of(), List.of(), List.of(), members.fields, members.methods, members.initializers,
							members.nested, false);
				}
				body.constants.add(new EnumConstant(pos, constant, arguments, constantBody));
				if (!eat(",")) {
					break;
				}
			}
			if (!at("}")) {
				expect(";");
			}
		}
		while (!eat("}")) {
			if (current().kind() == Kind.END) {
				throw error("expected '}' but found the end of the file");
			}
			member(name, kind, body);
		}
		return body;
	}

	private TypeName supertype() {
		int start = current().offset();
		TypeName type = typeName();
		if (type.dimensions() > 0 || type.diamond()) {
			throw new LispReadException("a class or an interface is expected here", location(start));
		}
		return type;
	}

	private void member(String className, JavaSyntax.Kind kind, Body into) {
		if (eat(";")) {
			return;
		}
		int from = current().offset();
		Set<String> modifiers = modifiers();
		int head = current().offset();
		int methods = into.methods.size();
		int fields = into.fields.size();
		List<JavaSyntax.Annotation> annotations = new ArrayList<>(outermost(from, head));
		member(className, kind, into, modifiers, annotations);
		if (!annotations.isEmpty()) {
			for (Method declared : into.methods.subList(methods, into.methods.size())) {
				this.declarationAnnotations.put(declared.pos(), List.copyOf(annotations));
				TypeName returned = declared.returnType();
				sites(annotations, declared.name().equals("<init>") ? "CONSTRUCTOR" : "METHOD",
						returned == null || returned.name().equals("void") ? null : returned);
			}
			for (Field declared : into.fields.subList(fields, into.fields.size())) {
				this.declarationAnnotations.put(declared.pos(), List.copyOf(annotations));
				sites(annotations, "FIELD", declared.type());
			}
		}
		suppressed(from, head);
	}

	/**
	 * A member, its modifiers read.
	 * @param annotations the annotations of its modifiers, to which those a method or a
	 * constructor writes between its type parameters and its type or name are added: its
	 * modifiers' too (JLS 8.4)
	 */
	private void member(String className, JavaSyntax.Kind kind, Body into, Set<String> modifiers,
			List<JavaSyntax.Annotation> annotations) {
		boolean inInterface = kind == JavaSyntax.Kind.INTERFACE;
		if (at("{")) {
			if (inInterface) {
				throw error("an interface has no initializer block");
			}
			int pos = current().offset();
			allowed(modifiers, pos, "synchronized", "volatile", "transient");
			this.memberFrame = modifiers.contains("static") ? "static" : "new";
			into.initializers.add(new Initializer(pos, modifiers.contains("static"), block()));
			return;
		}
		if (atTypeDeclaration()) {
			into.nested.add(typeDeclaration(modifiers));
			return;
		}
		List<JavaSyntax.TypeParameter> typeParameters = typeParameters();
		if (!typeParameters.isEmpty()) {
			for (JavaSyntax.Annotation written : annotationList()) {
				annotations.add(written);
				String name = written.name();
				modifiers.add("@" + (name.startsWith("java.lang.") ? name.substring("java.lang.".length()) : name));
			}
		}
		if (atIdentifier() && current().text().equals(className) && (peekIs(1, "(") || peekIs(1, "{"))) {
			if (inInterface) {
				throw error("an interface has no constructor");
			}
			int pos = current().offset();
			allowed(modifiers, pos, "synchronized", "volatile", "transient");
			this.p++;
			this.memberFrame = "new";
			if (at("{")) {
				if (kind != JavaSyntax.Kind.RECORD) {
					throw error("expected '(' but found '{'");
				}
				into.methods
					.add(new Method(pos, modifiers, null, "<init>", List.of(), block(), true, List.of(), List.of()));
				return;
			}
			List<Parameter> parameters = parameters(true);
			received(pos);
			List<TypeName> thrown = throwsClause();
			into.methods
				.add(new Method(pos, modifiers, null, "<init>", parameters, block(), false, typeParameters, thrown));
			return;
		}
		TypeName type = at("void") ? new TypeName(this.tokens.get(this.p++).offset(), "void", List.of(), false, 0)
				: typeName();
		int pos = current().offset();
		String name = identifier();
		this.memberFrame = at("(") ? name : modifiers.contains("static") || inInterface ? "static" : "new";
		if (at("(")) {
			allowed(modifiers, pos, "volatile", "transient");
			if (modifiers.contains("synchronized") && (inInterface || modifiers.contains("abstract"))) {
				throw new LispReadException(inInterface ? "modifier synchronized not allowed here"
						: "illegal combination of modifiers: abstract and synchronized", location(pos));
			}
			List<Parameter> parameters = parameters(true);
			received(pos);
			// int f()[]: the dimensions after the parameters are the outer ones of the
			// type returned (JLS 8.4)
			type = declared(type);
			List<TypeName> thrown = throwsClause();
			Block body = null;
			if (this.inAnnotationType && eat("default")) {
				this.elementDefaults.put(pos, elementValue(-1));
			}
			if (!eat(";")) {
				body = block();
			}
			into.methods.add(new Method(pos, modifiers, type, name, parameters, body, false, typeParameters, thrown));
			return;
		}
		if (!typeParameters.isEmpty()) {
			throw new LispReadException("a field declares no type parameter", location(typeParameters.get(0).pos()));
		}
		if (type.name().equals("void")) {
			throw error("expected '(' but found " + current().shown());
		}
		allowed(modifiers, pos, "synchronized");
		if (inInterface) {
			// a field of an interface is a constant
			allowed(modifiers, pos, "private", "protected", "volatile", "transient");
		}
		if (modifiers.contains("volatile") && modifiers.contains("final")) {
			throw new LispReadException("illegal combination of modifiers: final and volatile", location(pos));
		}
		while (true) {
			TypeName declared = declared(type);
			Expression initializer = eat("=") ? variableInitializer() : null;
			into.fields.add(new Field(pos, modifiers, declared, name, initializer));
			if (eat(";")) {
				return;
			}
			expect(",");
			pos = current().offset();
			name = identifier();
		}
	}

	/**
	 * Keeps the receiver parameter the list read last declared, by its declaration's
	 * position.
	 */
	private void received(int pos) {
		if (this.receiver != null) {
			this.receivers.put(pos, this.receiver);
		}
	}

	/** The types of a {@code throws} clause, none when there is no clause. */
	private List<TypeName> throwsClause() {
		List<TypeName> thrown = new ArrayList<>();
		if (eat("throws")) {
			do {
				thrown.add(typeName());
			}
			while (eat(","));
		}
		return thrown;
	}

	/**
	 * A parenthesized parameter list; a receiver parameter ahead of the others is left in
	 * {@link #receiver}.
	 * @param receiving whether the list may start with a receiver parameter: a method's
	 * or a constructor's
	 */
	private List<Parameter> parameters(boolean receiving) {
		expect("(");
		List<Parameter> parameters = new ArrayList<>();
		this.receiver = null;
		while (!eat(")")) {
			if (!parameters.isEmpty() || this.receiver != null) {
				expect(",");
			}
			int from = current().offset();
			List<JavaSyntax.Annotation> written = new ArrayList<>();
			boolean isFinal = finalModifier(written);
			int head = current().offset();
			TypeName type = typeName();
			// an annotation of a variable arity parameter's array type
			List<JavaSyntax.Annotation> arity = annotationList();
			boolean varargs = eat("...");
			if (varargs) {
				varargsAnnotated(type, arity);
				type = type.withDimensions(type.dimensions() + 1);
			}
			if (at("this") || (atIdentifier() && peekIs(1, ".") && peekIs(2, "this"))) {
				// the annotations ahead of a receiver are its type's
				if (!written.isEmpty()) {
					JavaSyntax.TypeAnnotations known = this.typeAnnotations.get(type.pos());
					Map<Integer, List<JavaSyntax.Annotation>> words = new java.util.HashMap<>(
							known == null ? Map.of() : known.words());
					List<JavaSyntax.Annotation> first = new ArrayList<>(written);
					first.addAll(words.getOrDefault(0, List.of()));
					words.put(0, first);
					typeAnnotated(type.pos(), type.name(), words, known == null ? List.of() : known.dimensions());
				}
				this.receiver = receiver(type, isFinal, varargs, receiving && parameters.isEmpty());
				continue;
			}
			sites(written, receiving ? "PARAMETER" : "RECORD_COMPONENT", type);
			int pos = current().offset();
			String name = identifier();
			if (varargs && (at("[") || at("@"))) {
				throw error("legacy array notation not allowed on variable-arity parameter");
			}
			type = declared(type);
			if (varargs && !at(")")) {
				throw error("a variable arity parameter must be the last parameter");
			}
			parameters.add(new Parameter(pos, type, name, varargs, isFinal));
			List<JavaSyntax.Annotation> annotations = outermost(from, head);
			if (!annotations.isEmpty()) {
				this.declarationAnnotations.put(pos, annotations);
			}
		}
		return parameters;
	}

	/**
	 * A receiver parameter's name, {@code this} or {@code Name.this}, the type ahead of
	 * it read (JLS 8.4): what the class's declarations decide of it is asked where they
	 * are read ({@code JavaClasses}).
	 * @param first whether it stands where a receiver may: first in a method's or a
	 * constructor's list
	 */
	private JavaSyntax.Receiver receiver(TypeName type, boolean isFinal, boolean varargs, boolean first) {
		int start = current().offset();
		String qualifier = at("this") ? null : identifier();
		int at = current().offset();
		if (qualifier != null) {
			expect(".");
		}
		int self = current().offset();
		expect("this");
		if (!first) {
			throw new LispReadException(
					"as of release 8, 'this' is allowed as the parameter name for the receiver type only",
					location(self));
		}
		if (isFinal) {
			throw new LispReadException("modifier final not allowed here", location(start));
		}
		if (varargs) {
			throw new LispReadException("varargs notation not allowed on receiver parameter",
					location(current().offset()));
		}
		return new JavaSyntax.Receiver(type, qualifier, start, at);
	}

	/**
	 * Annotations and {@code final} ahead of a variable: whether {@code final} was there.
	 */
	private boolean finalModifier() {
		return finalModifier(new ArrayList<>());
	}

	/** {@link #finalModifier()}, the annotations read added to {@code written}. */
	private boolean finalModifier(List<JavaSyntax.Annotation> written) {
		boolean isFinal = false;
		written.addAll(annotationList());
		while (eat("final")) {
			isFinal = true;
			written.addAll(annotationList());
		}
		return isFinal;
	}

	private String identifierOrUnnamed() {
		if (at("_")) {
			this.p++;
			return "_";
		}
		return identifier();
	}

	/** A type argument: a type, or a wildcard with the bound it has. */
	private TypeName typeArgument() {
		List<JavaSyntax.Annotation> leading = annotationList();
		if (!at("?")) {
			return typeName(leading);
		}
		int pos = this.tokens.get(this.p++).offset();
		leading = new ArrayList<>(leading);
		leading.addAll(annotationList());
		typeAnnotated(pos, "?", leading, List.of());
		if (eat("extends")) {
			return new TypeName(pos, "? extends", List.of(typeName()), false, 0);
		}
		if (eat("super")) {
			return new TypeName(pos, "? super", List.of(typeName()), false, 0);
		}
		return new TypeName(pos, "?", List.of(), false, 0);
	}

	/**
	 * Notes the annotations written inside a type, of its words (the first's ahead of the
	 * type) and of its dimensions, where it has some.
	 */
	private void typeAnnotated(int pos, String name, List<JavaSyntax.Annotation> leading,
			List<List<JavaSyntax.Annotation>> dimensions) {
		typeAnnotated(pos, name, leading.isEmpty() ? Map.of() : Map.of(0, List.copyOf(leading)), dimensions);
	}

	private void typeAnnotated(int pos, String name, Map<Integer, List<JavaSyntax.Annotation>> words,
			List<List<JavaSyntax.Annotation>> dimensions) {
		if (!words.isEmpty() || dimensions.stream().anyMatch(each -> !each.isEmpty())) {
			this.typeAnnotations.put(pos,
					new JavaSyntax.TypeAnnotations(name, Map.copyOf(words), List.copyOf(dimensions)));
		}
		else {
			this.typeAnnotations.remove(pos);
		}
	}

	/**
	 * Adds the annotations of a variable arity parameter's {@code ...} to its type's: an
	 * innermost dimension.
	 */
	private void varargsAnnotated(TypeName type, List<JavaSyntax.Annotation> written) {
		JavaSyntax.TypeAnnotations known = this.typeAnnotations.get(type.pos());
		List<List<JavaSyntax.Annotation>> dimensions = new ArrayList<>();
		for (int index = 0; index < type.dimensions(); index++) {
			dimensions
				.add(known == null || index >= known.dimensions().size() ? List.of() : known.dimensions().get(index));
		}
		dimensions.add(List.copyOf(written));
		typeAnnotated(type.pos(), type.name(), known == null ? Map.of() : known.words(), dimensions);
	}

	/** Type arguments written ahead of a method's name, {@code <A, B>}; none without. */
	private List<TypeName> typeArguments() {
		if (!eat("<")) {
			return List.of();
		}
		List<TypeName> arguments = new ArrayList<>();
		do {
			arguments.add(typeName());
		}
		while (eat(","));
		expect(">");
		return arguments;
	}

	private TypeName typeName() {
		return typeName(annotationList());
	}

	/**
	 * A type, the annotations ahead of it read: they and the ones written inside it are
	 * noted ({@link #typeAnnotated}).
	 */
	private TypeName typeName(List<JavaSyntax.Annotation> leading) {
		leading = new ArrayList<>(leading);
		leading.addAll(annotationList());
		int pos = current().offset();
		List<List<JavaSyntax.Annotation>> dimensions = new ArrayList<>();
		if (current().kind() == Kind.IDENTIFIER && PRIMITIVES.contains(current().text())) {
			String name = this.tokens.get(this.p++).text();
			TypeName read = new TypeName(pos, name, List.of(), false, dimensions(dimensions));
			typeAnnotated(pos, name, leading, dimensions);
			return read;
		}
		// Outer<A>.Inner<B>: the name is the whole dotted name, the prefix written with
		// arguments its enclosing type
		Map<Integer, List<JavaSyntax.Annotation>> words = new java.util.HashMap<>();
		if (!leading.isEmpty()) {
			words.put(0, List.copyOf(leading));
		}
		int word = 0;
		StringBuilder qualified = new StringBuilder(identifier());
		TypeName enclosing = null;
		while (true) {
			while (at(".")
					&& (peekIs(1, "@") || (peek(1).kind() == Kind.IDENTIFIER && !RESERVED.contains(peek(1).text())))) {
				this.p++;
				List<JavaSyntax.Annotation> written = annotationList();
				word++;
				if (!written.isEmpty()) {
					words.put(word, List.copyOf(written));
				}
				qualified.append('.').append(identifier());
			}
			List<TypeName> arguments = new ArrayList<>();
			boolean diamond = false;
			if (at("<")) {
				this.p++;
				if (eat(">")) {
					diamond = true;
				}
				else {
					do {
						arguments.add(typeArgument());
					}
					while (eat(","));
					expect(">");
				}
				if (at(".") && (peekIs(1, "@")
						|| (peek(1).kind() == Kind.IDENTIFIER && !RESERVED.contains(peek(1).text())))) {
					if (diamond) {
						throw error("illegal start of type");
					}
					enclosing = new TypeName(pos, qualified.toString(), List.copyOf(arguments), false, 0, enclosing);
					continue;
				}
			}
			TypeName read = new TypeName(pos, qualified.toString(), arguments, diamond, dimensions(dimensions),
					enclosing);
			typeAnnotated(pos, read.name(), words, dimensions);
			return read;
		}
	}

	/**
	 * Reads the {@code []} after a type: how many, the annotations of each added to
	 * {@code annotated}.
	 */
	private int dimensions(List<List<JavaSyntax.Annotation>> annotated) {
		int dimensions = 0;
		while (true) {
			int save = this.p;
			List<JavaSyntax.Annotation> written = annotationList();
			if (!at("[") || !peekIs(1, "]")) {
				this.p = save;
				return dimensions;
			}
			this.p += 2;
			dimensions++;
			annotated.add(List.copyOf(written));
		}
	}

	// ---- statements

	private Block block() {
		int pos = expect("{").offset();
		List<Statement> statements = new ArrayList<>();
		while (!eat("}")) {
			if (current().kind() == Kind.END) {
				throw error("expected '}' but found the end of the file");
			}
			statement(statements);
		}
		return new Block(pos, statements, this.tokens.get(this.p - 1).offset());
	}

	private Statement single() {
		int pos = current().offset();
		List<Statement> statements = new ArrayList<>();
		statement(statements);
		if (statements.size() == 1 && !(statements.get(0) instanceof LocalVariable)) {
			return statements.get(0);
		}
		if (!statements.isEmpty() && statements.get(0) instanceof LocalVariable) {
			throw new LispReadException("a variable declaration is not allowed here", location(pos));
		}
		return new Block(pos, statements);
	}

	/**
	 * Whether a local variable declaration starts here; the position is left as it was.
	 */
	private boolean atDeclaration() {
		int save = this.p;
		this.speculating++;
		try {
			finalModifier();
			typeName();
			if (!atIdentifier() && !at("_")) {
				return false;
			}
			return peekIs(1, "=") || peekIs(1, ";") || peekIs(1, ",") || peekIs(1, ":") || peekIs(1, "[")
					|| peekIs(1, "@");
		}
		catch (Unsupported ex) {
			throw ex;
		}
		catch (LispReadException ex) {
			return false;
		}
		finally {
			this.p = save;
			this.speculating--;
		}
	}

	/** A local variable declaration whose declarators are all of one type. */
	private LocalVariable localVariable() {
		int pos = current().offset();
		List<LocalVariable> declared = localVariables();
		if (declared.size() != 1) {
			throw new LispReadException("a variable declaration is not allowed here", location(pos));
		}
		return declared.get(0);
	}

	/**
	 * A local variable declaration: one per run of declarators of one type, as
	 * {@code int a[], b;} declares an {@code int[]} and an {@code int}.
	 */
	private List<LocalVariable> localVariables() {
		int from = current().offset();
		List<JavaSyntax.Annotation> written = new ArrayList<>();
		boolean isFinal = finalModifier(written);
		int pos = current().offset();
		TypeName type = typeName();
		sites(written, "LOCAL_VARIABLE", type.name().equals("var") ? null : type);
		List<LocalVariable> declared = new ArrayList<>();
		List<Declarator> declarators = new ArrayList<>();
		TypeName run = type;
		do {
			int at = current().offset();
			String name = identifierOrUnnamed();
			TypeName own = declared(type);
			if (own != type && type.name().equals("var")) {
				throw new LispReadException("'var' is not allowed as an element type of an array", location(pos));
			}
			if (!declarators.isEmpty() && own.dimensions() != run.dimensions()) {
				declared.add(new LocalVariable(pos, run, List.copyOf(declarators), isFinal));
				declarators.clear();
			}
			run = own;
			declarators.add(new Declarator(at, name, eat("=") ? variableInitializer() : null));
		}
		while (eat(","));
		declared.add(new LocalVariable(pos, run, List.copyOf(declarators), isFinal));
		suppressed(from, pos);
		return declared;
	}

	/**
	 * The type of a variable whose name may be followed by {@code []} (JLS 10.2): the
	 * dimensions written there are the outer ones of its type.
	 */
	private TypeName declared(TypeName type) {
		int pos = current().offset();
		List<List<JavaSyntax.Annotation>> annotated = new ArrayList<>();
		int dimensions = dimensions(annotated);
		if (dimensions == 0) {
			return type;
		}
		if (annotated.stream().anyMatch(each -> !each.isEmpty())) {
			throw unsupported("an annotation of an array dimension after a variable's name", pos);
		}
		return type.withDimensions(type.dimensions() + dimensions);
	}

	private Expression variableInitializer() {
		return at("{") ? arrayInitializer() : expression();
	}

	private ArrayInitializer arrayInitializer() {
		int pos = expect("{").offset();
		List<Expression> elements = new ArrayList<>();
		while (!eat("}")) {
			elements.add(variableInitializer());
			if (!at("}")) {
				expect(",");
			}
		}
		return new ArrayInitializer(pos, elements);
	}

	private Expression parenthesized() {
		expect("(");
		Expression expression = expression();
		expect(")");
		return expression;
	}

	private void statement(List<Statement> out) {
		JavaToken token = current();
		int pos = token.offset();
		if (at("{")) {
			out.add(block());
			return;
		}
		if (eat(";")) {
			out.add(new Empty(pos));
			return;
		}
		if (at("@") && atLocalClass()) {
			// an annotated local class
			Set<String> modifiers = modifiers();
			int head = current().offset();
			ClassDeclaration declaration = typeDeclaration(modifiers);
			suppressed(pos, head);
			out.add(new LocalClass(declaration.pos(), declaration));
			return;
		}
		if (token.kind() == Kind.IDENTIFIER) {
			switch (token.text()) {
				case "if": {
					this.p++;
					Expression condition = parenthesized();
					Statement then = single();
					out.add(new If(pos, condition, then, eat("else") ? single() : null));
					return;
				}
				case "while": {
					this.p++;
					Expression condition = parenthesized();
					out.add(new While(pos, condition, single()));
					return;
				}
				case "do": {
					this.p++;
					Statement body = single();
					expect("while");
					Expression condition = parenthesized();
					expect(";");
					out.add(new DoWhile(pos, body, condition));
					return;
				}
				case "for":
					this.p++;
					out.add(forStatement(pos));
					return;
				case "return": {
					this.p++;
					Expression value = at(";") ? null : expression();
					expect(";");
					out.add(new Return(pos, value));
					return;
				}
				case "break":
				case "continue": {
					this.p++;
					String label = at(";") ? null : identifier();
					expect(";");
					out.add(token.text().equals("break") ? new Break(pos, label) : new Continue(pos, label));
					return;
				}
				case "throw": {
					this.p++;
					Expression value = expression();
					expect(";");
					out.add(new Throw(pos, value));
					return;
				}
				case "try":
					this.p++;
					out.add(tryStatement(pos));
					return;
				case "switch":
					out.add(switchBlock());
					return;
				case "synchronized":
					if (peekIs(1, "(")) {
						this.p += 2;
						TypeName literal = classLock();
						Expression lock = literal != null ? null : expression();
						expect(")");
						out.add(new Synchronized(pos, lock, literal, block()));
						return;
					}
					break;
				case "assert": {
					this.p++;
					Expression condition = expression();
					Expression detail = null;
					if (at(":")) {
						this.p++;
						detail = expression();
					}
					expect(";");
					out.add(new JavaSyntax.Assert(pos, condition, detail));
					return;
				}
				case "yield":
					// a method named so is never called by its name alone (JLS 15.12)
					if (!peekIs(1, "=") && !peekIs(1, ".") && !peekIs(1, "[") && !peekIs(1, ":")
							&& !((peekIs(1, "++") || peekIs(1, "--")) && peekIs(2, ";"))) {
						this.p++;
						Expression value = expression();
						expect(";");
						out.add(new JavaSyntax.Yield(pos, value));
						return;
					}
					break;
				default:
			}
			if (atLocalClass()) {
				Set<String> modifiers = modifiers();
				if (modifiers.contains("static")) {
					throw new LispReadException("modifier static not allowed here", location(pos));
				}
				ClassDeclaration declaration = typeDeclaration(modifiers);
				out.add(new LocalClass(declaration.pos(), declaration));
				return;
			}
			if (atIdentifier() && peekIs(1, ":")) {
				String label = identifier();
				this.p++;
				List<Statement> labeled = new ArrayList<>();
				statement(labeled);
				if (labeled.size() != 1 || labeled.get(0) instanceof LocalVariable
						|| labeled.get(0) instanceof LocalClass) {
					throw new LispReadException("a declaration is not allowed here", location(pos));
				}
				out.add(new Labeled(pos, label, labeled.get(0)));
				return;
			}
		}
		if ((token.kind() == Kind.IDENTIFIER || at("@")) && atDeclaration()) {
			out.addAll(localVariables());
			expect(";");
			return;
		}
		Expression expression = expression();
		expect(";");
		out.add(new ExpressionStatement(pos, expression));
	}

	/** The qualified name an expression spells, or {@code null} when it spells none. */
	private static @Nullable String qualifiedName(Expression expression) {
		if (expression instanceof Name name) {
			return name.identifier();
		}
		if (expression instanceof Select select) {
			String prefix = qualifiedName(select.target());
			return prefix == null ? null : prefix + "." + select.name();
		}
		return null;
	}

	/**
	 * The class a literal {@code Name.class} names when one stands here as the whole lock
	 * of a {@code synchronized} statement, else {@code null}: the one place the subset
	 * has a class literal, where it is the object a {@code static synchronized} method of
	 * the class holds.
	 */
	private @Nullable TypeName classLock() {
		int save = this.p;
		if (current().kind() == Kind.IDENTIFIER && !RESERVED.contains(current().text())) {
			int pos = current().offset();
			StringBuilder qualified = new StringBuilder(identifier());
			while (at(".") && peek(1).kind() == Kind.IDENTIFIER && !RESERVED.contains(peek(1).text())) {
				this.p++;
				qualified.append('.').append(identifier());
			}
			if (at(".") && peekIs(1, "class") && peekIs(2, ")")) {
				this.p += 2;
				return new TypeName(pos, qualified.toString(), List.of(), false, 0);
			}
		}
		this.p = save;
		return null;
	}

	/** Whether a local class, interface, enum or record is declared here. */
	private boolean atLocalClass() {
		int save = this.p;
		try {
			modifiers();
			return atTypeDeclaration() && !at("@");
		}
		finally {
			this.p = save;
		}
	}

	/** A switch, from its keyword to the brace closing its block. */
	private JavaSyntax.Switch switchBlock() {
		int pos = expect("switch").offset();
		Expression selector = parenthesized();
		expect("{");
		List<JavaSyntax.SwitchCase> cases = new ArrayList<>();
		boolean arrow = false;
		boolean first = true;
		while (!eat("}")) {
			int at = current().offset();
			List<Expression> constants = new ArrayList<>();
			List<Pattern> patterns = new ArrayList<>();
			boolean hasNull = false;
			boolean hasDefault = false;
			Expression guard = null;
			if (eat("default")) {
				hasDefault = true;
			}
			else {
				expect("case");
				do {
					if (at("null")) {
						this.p++;
						hasNull = true;
					}
					else if (at("default")) {
						this.p++;
						hasDefault = true;
					}
					else if (atPattern()) {
						patterns.add(pattern());
					}
					else {
						constants.add(conditional());
					}
				}
				while (eat(","));
				if (at("when") && !patterns.isEmpty()) {
					this.p++;
					guard = binary(0);
				}
			}
			boolean arrowHere = at("->");
			if (!arrowHere && !at(":")) {
				throw error("expected '->' or ':' but found " + current().shown());
			}
			if (!first && arrowHere != arrow) {
				throw error("different case kinds used in the switch");
			}
			arrow = arrowHere;
			first = false;
			this.p++;
			List<Statement> body = new ArrayList<>();
			Expression value = null;
			if (arrow) {
				if (at("{")) {
					body.add(block());
				}
				else if (at("throw")) {
					statement(body);
				}
				else {
					value = expression();
					expect(";");
				}
			}
			else {
				while (!at("case") && !at("default") && !at("}")) {
					if (current().kind() == Kind.END) {
						throw error("expected '}' but found the end of the file");
					}
					statement(body);
				}
			}
			cases.add(new JavaSyntax.SwitchCase(at, constants, patterns, hasNull, hasDefault, guard, body, value));
		}
		return new JavaSyntax.Switch(pos, selector, cases, arrow, this.tokens.get(this.p - 1).offset());
	}

	/** Whether a pattern, and no constant expression, stands here. */
	private boolean atPattern() {
		if (at("final") || at("@")) {
			return true;
		}
		if (at("_")) {
			return true;
		}
		int save = this.p;
		this.speculating++;
		try {
			typeName();
			return atIdentifier() || at("_") || at("(");
		}
		catch (LispReadException ex) {
			return false;
		}
		finally {
			this.p = save;
			this.speculating--;
		}
	}

	private Pattern pattern() {
		int pos = current().offset();
		if (at("_")) {
			this.p++;
			return new JavaSyntax.TypePattern(pos, new TypeName(pos, "var", List.of(), false, 0), "_");
		}
		List<JavaSyntax.Annotation> written = new ArrayList<>();
		finalModifier(written);
		TypeName type = typeName();
		sites(written, "LOCAL_VARIABLE", type.name().equals("var") ? null : type);
		if (at("(")) {
			this.p++;
			List<Pattern> components = new ArrayList<>();
			while (!eat(")")) {
				if (!components.isEmpty()) {
					expect(",");
				}
				components.add(pattern());
			}
			return new RecordPattern(pos, type, components);
		}
		return new JavaSyntax.TypePattern(pos, type, identifierOrUnnamed());
	}

	private Statement forStatement(int pos) {
		expect("(");
		List<Statement> initializers = new ArrayList<>();
		if (!at(";")) {
			if (atDeclaration()) {
				List<LocalVariable> variables = localVariables();
				if (eat(":")) {
					LocalVariable variable = variables.get(0);
					Declarator declarator = variable.declarators().get(0);
					if (variables.size() != 1 || variable.declarators().size() != 1
							|| declarator.initializer() != null) {
						throw new LispReadException("malformed enhanced for", location(variable.pos()));
					}
					Expression iterable = expression();
					expect(")");
					return new ForEach(pos, variable.type(), declarator.name(), iterable, single());
				}
				initializers.addAll(variables);
			}
			else {
				do {
					int at = current().offset();
					initializers.add(new ExpressionStatement(at, expression()));
				}
				while (eat(","));
			}
		}
		expect(";");
		Expression condition = at(";") ? null : expression();
		expect(";");
		List<Expression> updates = new ArrayList<>();
		if (!at(")")) {
			do {
				updates.add(expression());
			}
			while (eat(","));
		}
		expect(")");
		return new For(pos, initializers, condition, updates, single());
	}

	private Statement tryStatement(int pos) {
		List<LocalVariable> resources = new ArrayList<>();
		if (eat("(")) {
			do {
				if (at(")")) {
					break;
				}
				resources.add(resource());
			}
			while (eat(";"));
			expect(")");
		}
		Block body = block();
		List<Catch> catches = new ArrayList<>();
		while (at("catch")) {
			int at = this.tokens.get(this.p++).offset();
			expect("(");
			List<JavaSyntax.Annotation> written = new ArrayList<>();
			finalModifier(written);
			List<TypeName> types = new ArrayList<>();
			types.add(typeName());
			sites(written, "PARAMETER", types.get(0));
			while (eat("|")) {
				types.add(typeName());
			}
			String name = identifierOrUnnamed();
			expect(")");
			catches.add(new Catch(at, List.copyOf(types), name, block()));
		}
		Block finallyBlock = eat("finally") ? block() : null;
		if (resources.isEmpty() && catches.isEmpty() && finallyBlock == null) {
			throw error("a try needs a catch or a finally");
		}
		if (resources.isEmpty()) {
			return new Try(pos, body, catches, finallyBlock);
		}
		Statement basic = withResources(resources, body);
		return catches.isEmpty() && finallyBlock == null ? basic
				: new Try(pos, new Block(pos, List.of(basic)), catches, finallyBlock);
	}

	/**
	 * A resource: a declaration, or a variable or a field named, which is declared here
	 * under a name of its own.
	 */
	private LocalVariable resource() {
		if (atDeclaration()) {
			LocalVariable declared = localVariable();
			if (declared.declarators().size() != 1 || declared.declarators().get(0).initializer() == null) {
				throw error("a resource is one variable with a value");
			}
			Declarator declarator = declared.declarators().get(0);
			return declarator.name().equals("_") ? new LocalVariable(declared.pos(), declared.type(),
					List.of(new Declarator(declarator.pos(), synthetic("%resource"), declarator.initializer())), true)
					: new LocalVariable(declared.pos(), declared.type(), declared.declarators(), true);
		}
		int at = current().offset();
		Expression named = expression();
		if (!(named instanceof Name) && !(named instanceof Select)) {
			throw error("the expression of a resource is a variable or a field");
		}
		return new LocalVariable(at, new TypeName(at, "var", List.of(), false, 0),
				List.of(new Declarator(at, synthetic("%resource"), named)), true);
	}

	/**
	 * The basic {@code try}-with-resources as the language specifies it, one resource a
	 * level: the resource declared, the body tried, what it throws kept, and the resource
	 * closed on the way out.
	 */
	private Statement withResources(List<LocalVariable> resources, Block body) {
		Statement inner = body;
		for (int i = resources.size() - 1; i >= 0; i--) {
			LocalVariable resource = resources.get(i);
			int at = resource.pos();
			String name = resource.declarators().get(0).name();
			String primary = synthetic("%primary");
			String thrown = synthetic("%thrown");
			TypeName throwable = new TypeName(at, "Throwable", List.of(), false, 0);
			Catch keep = new Catch(at, List.of(throwable), thrown,
					new Block(at,
							List.of(new ExpressionStatement(at,
									new Assign(at, "=", new Name(at, primary), new Name(at, thrown))),
									new Throw(at, new Name(at, thrown)))));
			inner = new Block(at, List.of(resource,
					new LocalVariable(at, throwable, List.of(new Declarator(at, primary, new NullLiteral(at))), false),
					new Try(at, inner instanceof Block block ? block : new Block(at, List.of(inner)), List.of(keep),
							new Block(at, List.of(new Close(resource.declarators().get(0).pos(), name, primary))))));
		}
		return inner;
	}

	private int synthetics;

	/** A name no program can write. */
	private String synthetic(String stem) {
		return stem + (this.synthetics++);
	}

	// ---- expressions

	/**
	 * The operator standing here, adjacent {@code >} tokens joined into one, or
	 * {@code null}; {@link #operatorWidth} is how many tokens it spans.
	 */
	private @Nullable String operator() {
		JavaToken token = current();
		this.operatorWidth = 1;
		if (token.is("instanceof")) {
			return "instanceof";
		}
		if (token.kind() != Kind.OPERATOR) {
			return null;
		}
		if (!token.text().equals(">")) {
			return token.text();
		}
		StringBuilder joined = new StringBuilder(">");
		int width = 1;
		while (width < 3 && peek(width).is(">") && peek(width).offset() == token.offset() + width) {
			joined.append('>');
			width++;
		}
		if (peek(width).is("=") && peek(width).offset() == token.offset() + width) {
			joined.append('=');
			width++;
		}
		this.operatorWidth = width;
		return joined.toString();
	}

	private Expression expression() {
		if (atLambda()) {
			return lambda();
		}
		Expression left = conditional();
		String operator = operator();
		if (operator != null && ASSIGNMENTS.contains(operator)) {
			int pos = current().offset();
			this.p += this.operatorWidth;
			Expression value = expression();
			return new Assign(pos, operator.equals("=") ? "=" : operator.substring(0, operator.length() - 1), left,
					value);
		}
		return left;
	}

	private Expression conditional() {
		Expression condition = binary(0);
		if (at("?")) {
			int pos = this.tokens.get(this.p++).offset();
			Expression whenTrue = atLambda() ? lambda() : expression();
			expect(":");
			Expression whenFalse = atLambda() ? lambda() : conditional();
			return new Conditional(pos, condition, whenTrue, whenFalse, false);
		}
		return condition;
	}

	private Expression binary(int level) {
		if (level == LEVELS.size()) {
			return unary();
		}
		Expression left = binary(level + 1);
		while (true) {
			String operator = operator();
			if (operator == null || !LEVELS.get(level).contains(operator)) {
				return left;
			}
			int pos = current().offset();
			this.p += this.operatorWidth;
			if (operator.equals("instanceof")) {
				if (atPattern() && !at("_")) {
					left = new InstanceOf(pos, left, null, pattern());
				}
				else {
					left = new InstanceOf(pos, left, typeName(), null);
				}
			}
			else {
				left = new Binary(pos, operator, left, binary(level + 1));
			}
		}
	}

	private Expression unary() {
		JavaToken token = current();
		int pos = token.offset();
		if (token.kind() == Kind.OPERATOR) {
			switch (token.text()) {
				case "-":
					this.p++;
					if (current().kind() == Kind.INT || current().kind() == Kind.LONG) {
						return postfix(integer(true));
					}
					return new Unary(pos, "-", unary(), false);
				case "+", "!", "~", "++", "--":
					this.p++;
					return new Unary(pos, token.text(), unary(), false);
				case "(":
					if (!atLambda() && atCast()) {
						this.p++;
						TypeName type = typeName();
						List<TypeName> also = new ArrayList<>();
						while (eat("&")) {
							also.add(typeName());
						}
						expect(")");
						return new Cast(pos, type, atLambda() ? lambda() : unary(), List.copyOf(also));
					}
					break;
				default:
			}
		}
		return postfix(primary());
	}

	private boolean atCast() {
		int save = this.p;
		this.speculating++;
		try {
			this.p++;
			TypeName type = typeName();
			boolean intersection = at("&");
			while (eat("&")) {
				typeName();
			}
			if (!eat(")")) {
				return false;
			}
			if (PRIMITIVES.contains(type.name()) && type.dimensions() == 0) {
				return true;
			}
			JavaToken next = current();
			if (intersection) {
				// (a & b) is an expression unless an operand follows it
				return next.kind() == Kind.IDENTIFIER && !next.text().equals("instanceof") || next.is("(");
			}
			return switch (next.kind()) {
				case STRING, CHAR, INT, LONG, FLOAT, DOUBLE -> true;
				case IDENTIFIER -> !next.text().equals("instanceof");
				case OPERATOR -> next.text().equals("(") || next.text().equals("!") || next.text().equals("~");
				default -> false;
			};
		}
		catch (Unsupported ex) {
			throw ex;
		}
		catch (LispReadException ex) {
			return false;
		}
		finally {
			this.p = save;
			this.speculating--;
		}
	}

	private boolean atLambda() {
		if (atIdentifier() || at("_")) {
			return peekIs(1, "->");
		}
		if (!at("(")) {
			return false;
		}
		int depth = 0;
		int i = this.p;
		do {
			JavaToken token = this.tokens.get(i);
			if (token.kind() == Kind.END) {
				return false;
			}
			if (token.is("(")) {
				depth++;
			}
			else if (token.is(")")) {
				depth--;
			}
			i++;
		}
		while (depth > 0);
		return this.tokens.get(i).is("->");
	}

	private Expression lambda() {
		int pos = current().offset();
		lambdaMethod(pos);
		List<Parameter> parameters = new ArrayList<>();
		if (eat("(")) {
			while (!eat(")")) {
				if (!parameters.isEmpty()) {
					expect(",");
				}
				List<JavaSyntax.Annotation> written = new ArrayList<>();
				finalModifier(written);
				int at = current().offset();
				if ((atIdentifier() || at("_")) && (peekIs(1, ",") || peekIs(1, ")"))) {
					sites(written, "PARAMETER", null);
					parameters.add(new Parameter(at, null, identifierOrUnnamed()));
				}
				else {
					TypeName type = typeName();
					sites(written, "PARAMETER", type.name().equals("var") ? null : type);
					at = current().offset();
					String name = identifierOrUnnamed();
					TypeName declared = declared(type);
					if (declared != type && type.name().equals("var")) {
						throw new LispReadException("'var' is not allowed as an element type of an array",
								location(type.pos()));
					}
					parameters.add(new Parameter(at, type.name().equals("var") ? null : declared, name));
				}
			}
		}
		else {
			parameters.add(new Parameter(pos, null, identifierOrUnnamed()));
		}
		expect("->");
		return at("{") ? new Lambda(pos, parameters, null, block()) : new Lambda(pos, parameters, expression(), null);
	}

	private List<Expression> arguments() {
		expect("(");
		List<Expression> arguments = new ArrayList<>();
		while (!eat(")")) {
			if (!arguments.isEmpty()) {
				expect(",");
			}
			arguments.add(expression());
		}
		return arguments;
	}

	/** An integer literal at the current token, negated when a minus stood before it. */
	private Expression integer(boolean negative) {
		JavaToken token = this.tokens.get(this.p++);
		boolean isLong = token.kind() == Kind.LONG;
		BigInteger value = java.util.Objects.requireNonNull(token.integer());
		BigInteger limit = isLong ? LONG_LIMIT : INT_LIMIT;
		if (token.decimal()) {
			if (value.compareTo(limit) > 0 || (!negative && value.compareTo(limit) == 0)) {
				throw new LispReadException("integer number too large", location(token.offset()));
			}
			if (negative) {
				value = value.negate();
			}
		}
		else {
			if (value.bitLength() > (isLong ? 64 : 32)) {
				throw new LispReadException("integer number too large", location(token.offset()));
			}
			// a literal in another base may fill the sign bit
			if (value.compareTo(limit) >= 0) {
				value = value.subtract(limit.shiftLeft(1));
			}
			if (negative) {
				value = value.negate();
				if (value.compareTo(limit) == 0) {
					value = value.negate();
				}
			}
		}
		return new IntLiteral(token.offset(), value.longValue(), isLong);
	}

	private Expression primary() {
		JavaToken token = current();
		int pos = token.offset();
		switch (token.kind()) {
			case INT, LONG:
				return integer(false);
			case DOUBLE, FLOAT:
				this.p++;
				return new DoubleLiteral(pos, token.number(), token.kind() == JavaToken.Kind.FLOAT);
			case CHAR:
				this.p++;
				return new CharLiteral(pos, (int) token.number());
			case STRING:
				this.p++;
				return new StringLiteral(pos, token.text());
			case OPERATOR:
				if (token.text().equals("(")) {
					this.p++;
					Expression expression = expression();
					expect(")");
					return expression instanceof Conditional conditional && !conditional.parenthesized()
							? new Conditional(conditional.pos(), conditional.condition(), conditional.whenTrue(),
									conditional.whenFalse(), true)
							: expression;
				}
				throw error("unexpected " + token.shown());
			case END:
				throw error("unexpected end of the file");
			default:
		}
		switch (token.text()) {
			case "true", "false":
				this.p++;
				return new BooleanLiteral(pos, token.text().equals("true"));
			case "null":
				this.p++;
				return new NullLiteral(pos);
			case "this":
				this.p++;
				return at("(") ? new ConstructorCall(pos, false, arguments()) : new This(pos);
			case "super": {
				this.p++;
				if (at("(")) {
					return new ConstructorCall(pos, true, arguments());
				}
				if (at("::")) {
					int at = this.tokens.get(this.p++).offset();
					// a method a compiler makes calls the superclass's
					lambdaMethod(at);
					List<TypeName> typeArguments = typeArguments();
					return new JavaSyntax.MethodReference(at, null, null, identifier(), true, typeArguments);
				}
				expect(".");
				List<TypeName> typeArguments = typeArguments();
				int at = current().offset();
				String name = identifier();
				if (!at("(")) {
					return new Select(at, new JavaSyntax.Super(pos, null), name);
				}
				return new Call(at, null, name, arguments(), true, typeArguments);
			}
			case "new":
				this.p++;
				return creation(pos, null);
			case "switch":
				return switchBlock();
			default:
		}
		TypeName referenced = referencedType();
		if (referenced != null) {
			int at = expect("::").offset();
			if (referenced.dimensions() > 0 && at("new")) {
				// an array's constructor is a method a compiler makes
				lambdaMethod(at);
			}
			List<TypeName> typeArguments = typeArguments();
			return new JavaSyntax.MethodReference(at, null, referenced,
					at("new") ? this.tokens.get(this.p++).text() : identifier(), false, typeArguments);
		}
		if (PRIMITIVES.contains(token.text()) || token.text().equals("void")) {
			// int.class, void.class, int[].class
			this.p++;
			return classLiteral(pos, token.text());
		}
		String name = identifier();
		return at("(") ? new Call(pos, null, name, arguments(), false) : new Name(pos, name);
	}

	/**
	 * A class literal from the brackets after its type's name: {@code int.class},
	 * {@code String[][].class}.
	 */
	private Expression classLiteral(int pos, String named) {
		int dimensions = 0;
		while (at("[")) {
			this.p++;
			expect("]");
			dimensions++;
		}
		expect(".");
		if (!at("class")) {
			throw error("expected class but found " + current().shown());
		}
		int literal = this.tokens.get(this.p++).offset();
		return new JavaSyntax.ClassLiteral(literal, new TypeName(pos, named, List.of(), false, dimensions));
	}

	/**
	 * The type ahead of a method reference's {@code ::} when no expression spells it --
	 * an array type, a parameterized type --, or {@code null}; the position is left as it
	 * was without one.
	 */
	private @Nullable TypeName referencedType() {
		if (current().kind() != Kind.IDENTIFIER
				|| RESERVED.contains(current().text()) && !PRIMITIVES.contains(current().text())) {
			return null;
		}
		int save = this.p;
		this.speculating++;
		try {
			TypeName type = typeName();
			if (at("::") && (type.dimensions() > 0 || !type.arguments().isEmpty() || type.enclosing() != null)) {
				return type;
			}
		}
		catch (Unsupported ex) {
			// read again as an expression, which says what it is
		}
		catch (LispReadException ex) {
			// no type stands here
		}
		finally {
			this.speculating--;
		}
		this.p = save;
		return null;
	}

	private Expression creation(int pos, @Nullable Expression outer) {
		List<TypeName> typeArguments = typeArguments();
		annotations();
		TypeName type = typeName();
		if (!typeArguments.isEmpty() && !at("(")) {
			throw error("expected '(' but found " + current().shown());
		}
		if (type.dimensions() > 0) {
			// new T[]{..}
			if (!at("{")) {
				throw error("expected '{' but found " + current().shown());
			}
			return new NewArray(pos, type, List.of(), arrayInitializer());
		}
		if (at("[") && outer == null) {
			List<Expression> lengths = new ArrayList<>();
			int dimensions = 0;
			while (at("[") && !peekIs(1, "]")) {
				this.p++;
				lengths.add(expression());
				expect("]");
				dimensions++;
			}
			while (at("[") && peekIs(1, "]")) {
				this.p += 2;
				dimensions++;
			}
			return new NewArray(pos,
					new TypeName(type.pos(), type.name(), type.arguments(), false, dimensions, type.enclosing()),
					lengths, null);
		}
		List<Expression> arguments = arguments();
		ClassDeclaration body = null;
		if (at("{")) {
			Body members = body("", JavaSyntax.Kind.CLASS);
			body = new ClassDeclaration(pos, Set.of(), JavaSyntax.Kind.CLASS, "", null, List.of(), List.of(), List.of(),
					List.of(), members.fields, members.methods, members.initializers, members.nested, false);
		}
		return new New(pos, type, arguments, body, outer, typeArguments);
	}

	private Expression postfix(Expression expression) {
		while (true) {
			int pos = current().offset();
			if (eat(".")) {
				List<TypeName> typeArguments = typeArguments();
				if (!typeArguments.isEmpty()) {
					int at = current().offset();
					expression = new Call(at, expression, identifier(), arguments(), false, typeArguments);
					continue;
				}
				if (at("new")) {
					int at = this.tokens.get(this.p++).offset();
					expression = creation(at, expression);
					continue;
				}
				if (at("this")) {
					expression = new QualifiedThis(this.tokens.get(this.p++).offset(), expression);
					continue;
				}
				if (at("super")) {
					int at = this.tokens.get(this.p++).offset();
					if (at("(")) {
						// outer.super(..): the instance around an inner superclass
						expression = new ConstructorCall(at, true, arguments(), expression);
						continue;
					}
					if (at("::")) {
						// I.super::m, Outer.super::m: a method a compiler makes calls the
						// one above
						int reference = this.tokens.get(this.p++).offset();
						lambdaMethod(reference);
						List<TypeName> referenceArguments = typeArguments();
						expression = new JavaSyntax.MethodReference(reference, expression, null, identifier(), true,
								referenceArguments);
						continue;
					}
					// I.super.m(..), Outer.super.m(..), Outer.super.x
					expect(".");
					List<TypeName> superArguments = typeArguments();
					int named = current().offset();
					String name = identifier();
					expression = at("(") ? new Call(named, expression, name, arguments(), true, superArguments)
							: new Select(named, new JavaSyntax.Super(at, expression), name);
					continue;
				}
				if (at("class")) {
					String named = qualifiedName(expression);
					if (named == null) {
						throw unsupported("a class literal");
					}
					int literal = this.tokens.get(this.p++).offset();
					expression = new JavaSyntax.ClassLiteral(literal,
							new TypeName(expression.pos(), named, List.of(), false, 0));
					continue;
				}
				int at = current().offset();
				String name = identifier();
				expression = at("(") ? new Call(at, expression, name, arguments(), false)
						: new Select(at, expression, name);
			}
			else if (at("[")) {
				if (peekIs(1, "]")) {
					// Name[].class
					String named = qualifiedName(expression);
					if (named == null) {
						throw error("expected an expression but found " + peek(1).shown());
					}
					expression = classLiteral(expression.pos(), named);
					continue;
				}
				this.p++;
				expression = new Index(pos, expression, expression());
				expect("]");
			}
			else if (at("++") || at("--")) {
				expression = new Unary(pos, this.tokens.get(this.p++).text(), expression, true);
			}
			else if (at("::")) {
				int at = this.tokens.get(this.p++).offset();
				List<TypeName> typeArguments = typeArguments();
				expression = new JavaSyntax.MethodReference(at, expression, null,
						at("new") ? this.tokens.get(this.p++).text() : identifier(), false, typeArguments);
			}
			else {
				return expression;
			}
		}
	}

}
