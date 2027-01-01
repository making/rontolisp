package am.ik.rontolisp.compiler;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

/**
 * The {@link JavaClassLookup} over the running JVM: {@link Class#forName} (without
 * initializing the class) and {@link Class}'s own member queries. It is the interpreter's
 * -- the classes it resolves against are the classes it calls -- and the reference the
 * class-file lookup is tested against.
 * <p>
 * A type is canonical per {@link Class} (so kinds compare by identity), and it answers
 * the reflective member it describes ({@link Type#type()}, {@link Member#executable()},
 * {@link FieldMember#field()}) so the interpreter invokes exactly what was resolved.
 */
public final class ReflectiveJavaClasses implements JavaClassLookup {

	private static final ClassValue<Type> TYPES = new ClassValue<>() {
		@Override
		protected Type computeValue(Class<?> type) {
			return new Type(type);
		}
	};

	private static final ClassValue<JavaImplementationType> IMPLEMENTATIONS = new ClassValue<>() {
		@Override
		protected JavaImplementationType computeValue(Class<?> iface) {
			return new JavaImplementationType(List.of(of(iface)));
		}
	};

	// A java:proxy of several interfaces: canonical per list, never cleared (a kind
	// compares by identity), as few as the program's distinct interface lists.
	private static final ConcurrentHashMap<List<JavaType>, JavaImplementationType> SEVERAL = new ConcurrentHashMap<>();

	// A java:subclass of a superclass and extra interfaces: canonical per
	// (superclass, interfaces), never cleared, like SEVERAL.
	private static final ConcurrentHashMap<List<JavaType>, JavaImplementationType> SUBCLASSES = new ConcurrentHashMap<>();

	private static final Map<String, Class<?>> PRIMITIVES = Map.of("boolean", boolean.class, "byte", byte.class, "char",
			char.class, "short", short.class, "int", int.class, "long", long.class, "float", float.class, "double",
			double.class, "void", void.class);

	private static final ReflectiveJavaClasses INSTANCE = new ReflectiveJavaClasses(
			ReflectiveJavaClasses.class.getClassLoader());

	private final ClassLoader loader;

	// Class.forName is ~500 ns; a name's answer (including "absent") is remembered.
	private final ConcurrentHashMap<String, Object> byName = new ConcurrentHashMap<>();

	private static final Object ABSENT = new Object();

	// A GraalVM native image, whose reflection answers what its build registered.
	private static final boolean IN_IMAGE = System.getProperty("org.graalvm.nativeimage.imagecode") != null;

	private static final int CACHE_LIMIT = 4096;

	private ReflectiveJavaClasses(ClassLoader loader) {
		this.loader = loader;
	}

	/**
	 * @return the lookup over the classes visible to this class's loader
	 */
	public static ReflectiveJavaClasses instance() {
		return INSTANCE;
	}

	/**
	 * The lookup over the classes a loader sees -- a program's Java class path on top of
	 * the classes rontolisp runs with. A type stays canonical per {@link Class}, so the
	 * lookups of two loaders agree on every class both see. The caller keeps the lookup
	 * for as long as it uses the loader: its cache of names lives in it.
	 * @param loader the loader names are resolved through
	 * @return a lookup over it ({@link #instance()} for rontolisp's own loader)
	 */
	public static ReflectiveJavaClasses over(ClassLoader loader) {
		return loader == INSTANCE.loader ? INSTANCE : new ReflectiveJavaClasses(loader);
	}

	/**
	 * @return the loader names are resolved through
	 */
	public ClassLoader loader() {
		return this.loader;
	}

	/**
	 * The type of a loaded class.
	 * @param type the class
	 * @return its canonical type
	 */
	public static Type of(Class<?> type) {
		return TYPES.get(type);
	}

	@Override
	public @Nullable Type find(String name) {
		Object cached = this.byName.get(name);
		if (cached == null) {
			Class<?> type = load(name, this.loader);
			cached = type == null ? ABSENT : type;
			if (this.byName.size() >= CACHE_LIMIT) {
				this.byName.clear();
			}
			this.byName.put(name, cached);
		}
		return cached instanceof Class<?> type ? of(type) : null;
	}

	@Override
	public JavaImplementationType implementationOf(JavaType iface) {
		return IMPLEMENTATIONS.get(((Type) iface).type());
	}

	@Override
	public JavaImplementationType implementationOf(List<JavaType> interfaces) {
		if (interfaces.size() == 1) {
			return implementationOf(interfaces.get(0));
		}
		return SEVERAL.computeIfAbsent(List.copyOf(interfaces), JavaImplementationType::new);
	}

	@Override
	public JavaImplementationType subclassOf(JavaType superclass, List<JavaType> interfaces) {
		List<JavaType> key = new ArrayList<>(interfaces.size() + 1);
		key.add(superclass);
		key.addAll(interfaces);
		return SUBCLASSES.computeIfAbsent(List.copyOf(key),
				types -> new JavaImplementationType(types.get(0), types.subList(1, types.size())));
	}

	private static @Nullable Class<?> load(String name, ClassLoader loader) {
		Class<?> primitive = PRIMITIVES.get(name);
		if (primitive != null) {
			return primitive;
		}
		try {
			return Class.forName(name, false, loader);
		}
		catch (ClassNotFoundException | LinkageError ex) {
			return null;
		}
	}

	/** A loaded class. */
	public static final class Type implements JavaType {

		private final Class<?> type;

		private final ConcurrentHashMap<String, List<Member>> methods = new ConcurrentHashMap<>();

		private volatile @Nullable List<Member> constructors;

		private volatile @Nullable List<Member> publicMethods;

		private volatile @Nullable List<Member> overridableMethods;

		private volatile @Nullable List<Member> subclassConstructors;

		private final ConcurrentHashMap<String, java.util.Optional<FieldMember>> fields = new ConcurrentHashMap<>();

		Type(Class<?> type) {
			this.type = type;
		}

		/**
		 * @return the class
		 */
		public Class<?> type() {
			return this.type;
		}

		@Override
		public String name() {
			return this.type.getName();
		}

		@Override
		public boolean isPrimitive() {
			return this.type.isPrimitive();
		}

		@Override
		public boolean isArray() {
			return this.type.isArray();
		}

		@Override
		public @Nullable JavaType componentType() {
			Class<?> component = this.type.getComponentType();
			return component == null ? null : of(component);
		}

		@Override
		public boolean isInterface() {
			return this.type.isInterface();
		}

		@Override
		public boolean isFinal() {
			return this.type.isPrimitive() || this.type.isArray() || Modifier.isFinal(this.type.getModifiers());
		}

		// The class file's ACC_PUBLIC, which getModifiers() does not answer for a member
		// class: javac writes a protected one as public there.
		@Override
		public boolean isPublic() {
			if (this.type.isPrimitive()) {
				return true;
			}
			if (this.type.isArray()) {
				return of(this.type.componentType()).isPublic();
			}
			int modifiers = this.type.getModifiers();
			return Modifier.isPublic(modifiers) || (this.type.isMemberClass() && Modifier.isProtected(modifiers));
		}

		@Override
		public boolean isAbstract() {
			return !this.type.isPrimitive() && !this.type.isArray() && Modifier.isAbstract(this.type.getModifiers());
		}

		@Override
		public @Nullable String superclassName() {
			Class<?> superclass = this.type.getSuperclass();
			return superclass == null ? null : superclass.getName();
		}

		@Override
		public List<String> interfaceNames() {
			List<String> names = new ArrayList<>();
			for (Class<?> iface : this.type.getInterfaces()) {
				names.add(iface.getName());
			}
			return names;
		}

		@Override
		public boolean hasPublicFields() {
			return this.type.getFields().length > 0;
		}

		@Override
		public boolean isAssignableFrom(JavaType other) {
			if (other instanceof JavaImplementationType implementation) {
				return implementation.isAssignableTo(this);
			}
			return other instanceof Type t && this.type.isAssignableFrom(t.type);
		}

		@Override
		public List<Member> methods(String name) {
			List<Member> cached = this.methods.get(name);
			if (cached == null) {
				List<Member> candidates = new ArrayList<>();
				// A native image answers a registered class's members, and of an
				// unregistered one those it inherits from a registered one and does not
				// override. A member it overrides still runs on it, registered where it
				// is declared (a host exception's Throwable.getMessage, whatever its
				// class; a map entry's Map.Entry.getKey, whose class is private), so the
				// class is read through its superclasses and interfaces for the
				// parameter lists it does not answer, which a JVM's getMethods() has.
				for (Class<?> current = this.type; current != null
						&& (IN_IMAGE || candidates.isEmpty()); current = current.getSuperclass()) {
					for (Method method : current.getMethods()) {
						if (method.getName().equals(name) && (current == this.type || lacks(candidates, method))) {
							Method accessible = accessibleMethod(this.type, method);
							if (accessible != null) {
								candidates.add(new Member(accessible));
							}
						}
					}
				}
				if (IN_IMAGE) {
					for (Class<?> current = this.type; current != null; current = current.getSuperclass()) {
						addImplemented(current, name, candidates);
					}
				}
				cached = List.copyOf(candidates);
				this.methods.put(name, cached);
			}
			return cached;
		}

		@Override
		public List<Member> publicMethods() {
			List<Member> cached = this.publicMethods;
			if (cached == null) {
				List<Member> list = new ArrayList<>();
				for (Class<?> current = this.type; current != null
						&& list.isEmpty(); current = current.getSuperclass()) {
					for (Method method : current.getMethods()) {
						list.add(new Member(method));
					}
				}
				cached = List.copyOf(list);
				this.publicMethods = cached;
			}
			return cached;
		}

		@Override
		public List<Member> constructors() {
			List<Member> cached = this.constructors;
			if (cached == null) {
				List<Member> list = new ArrayList<>();
				for (Constructor<?> constructor : this.type.getConstructors()) {
					list.add(new Member(constructor));
				}
				cached = List.copyOf(list);
				this.constructors = cached;
			}
			return cached;
		}

		// Every public or protected non-final non-static instance method this class or
		// one of its superclasses declares (bridge and synthetic ones never), the most
		// derived declaration of a signature winning and covariant return-type variants
		// all kept: what a generated subclass may override. Of an interface, nothing.
		@Override
		public List<Member> overridableMethods() {
			List<Member> cached = this.overridableMethods;
			if (cached == null) {
				Map<OverridableKey, List<Member>> merged = new java.util.LinkedHashMap<>();
				for (Class<?> current = this.type; current != null; current = current.getSuperclass()) {
					for (Method method : current.getDeclaredMethods()) {
						int modifiers = method.getModifiers();
						if (method.isSynthetic() || method.isBridge() || Modifier.isStatic(modifiers)
								|| Modifier.isFinal(modifiers) || Modifier.isPrivate(modifiers)
								|| (!Modifier.isPublic(modifiers) && !Modifier.isProtected(modifiers))) {
							continue;
						}
						OverridableKey key = new OverridableKey(method.getName(), List.of(method.getParameterTypes()),
								method.getReturnType());
						List<Member> list = merged.get(key);
						if (list == null) {
							merged.put(key, list = new ArrayList<>());
						}
						// The walk is subclass-first: an existing declaration is the
						// same or more derived, so it shadows this one.
						boolean shadowed = false;
						for (Member existing : list) {
							if (existing.executable() instanceof Method) {
								shadowed = true;
								break;
							}
						}
						if (!shadowed) {
							list.add(new Member(method));
						}
					}
				}
				List<Member> list = new ArrayList<>();
				for (List<Member> group : merged.values()) {
					list.addAll(group);
				}
				cached = List.copyOf(list);
				this.overridableMethods = cached;
			}
			return cached;
		}

		// The public and the protected constructors: a subclass calls even a protected
		// superclass constructor, through its own generated constructor (which needs no
		// reflective access to it).
		@Override
		public List<Member> subclassConstructors() {
			List<Member> cached = this.subclassConstructors;
			if (cached == null) {
				List<Member> list = new ArrayList<>();
				for (Constructor<?> constructor : this.type.getDeclaredConstructors()) {
					int modifiers = constructor.getModifiers();
					if (Modifier.isPublic(modifiers) || Modifier.isProtected(modifiers)) {
						list.add(new Member(constructor));
					}
				}
				cached = List.copyOf(list);
				this.subclassConstructors = cached;
			}
			return cached;
		}

		@Override
		public @Nullable FieldMember field(String name) {
			java.util.Optional<FieldMember> cached = this.fields.get(name);
			if (cached == null) {
				FieldMember found;
				try {
					found = new FieldMember(this.type.getField(name));
				}
				catch (NoSuchFieldException ex) {
					found = null;
				}
				cached = java.util.Optional.ofNullable(found);
				this.fields.put(name, cached);
			}
			return cached.orElse(null);
		}

		@Override
		public boolean isAccessible() {
			// Public as the class file says it (what reflective access checks too), so a
			// protected member class of an exported package is accessible.
			Module module = this.type.getModule();
			return !module.isNamed() || (isPublic() && module.isExported(this.type.getPackageName()));
		}

		@Override
		public String toString() {
			return name();
		}

	}

	/** A public method or constructor. */
	public static final class Member implements JavaExecutable {

		private final Executable executable;

		private final List<Type> parameterTypes;

		Member(Executable executable) {
			this.executable = executable;
			Class<?>[] params = executable.getParameterTypes();
			List<Type> types = new ArrayList<>(params.length);
			for (Class<?> p : params) {
				types.add(of(p));
			}
			this.parameterTypes = List.copyOf(types);
		}

		/**
		 * @return the reflective method or constructor
		 */
		public Executable executable() {
			return this.executable;
		}

		@Override
		public JavaType declaringClass() {
			return of(this.executable.getDeclaringClass());
		}

		@Override
		public String name() {
			return this.executable instanceof Constructor<?> ? "<init>" : this.executable.getName();
		}

		@Override
		public List<Type> parameterTypes() {
			return this.parameterTypes;
		}

		@Override
		public JavaType returnType() {
			return this.executable instanceof Method method ? of(method.getReturnType())
					: of(this.executable.getDeclaringClass());
		}

		@Override
		public boolean isVarArgs() {
			return this.executable.isVarArgs();
		}

		@Override
		public boolean isStatic() {
			return Modifier.isStatic(this.executable.getModifiers());
		}

		@Override
		public boolean isConstructor() {
			return this.executable instanceof Constructor<?>;
		}

		@Override
		public boolean isSynthetic() {
			return this.executable.isSynthetic();
		}

		@Override
		public boolean isBridge() {
			return this.executable instanceof Method method && method.isBridge();
		}

		@Override
		public boolean isAbstract() {
			return Modifier.isAbstract(this.executable.getModifiers());
		}

		@Override
		public boolean isPublic() {
			return Modifier.isPublic(this.executable.getModifiers());
		}

		@Override
		public boolean isProtected() {
			return Modifier.isProtected(this.executable.getModifiers());
		}

		@Override
		public String toString() {
			return this.executable.toString();
		}

	}

	/** A (name, parameters, return type) key of the overridable-methods merge. */
	private record OverridableKey(String name, List<Class<?>> params, Class<?> returns) {
	}

	/** A public field. */
	public static final class FieldMember implements JavaField {

		private final Field field;

		FieldMember(Field field) {
			this.field = field;
		}

		/**
		 * @return the reflective field
		 */
		public Field field() {
			return this.field;
		}

		@Override
		public JavaType declaringClass() {
			return of(this.field.getDeclaringClass());
		}

		@Override
		public String name() {
			return this.field.getName();
		}

		@Override
		public JavaType type() {
			return of(this.field.getType());
		}

		@Override
		public boolean isStatic() {
			return Modifier.isStatic(this.field.getModifiers());
		}

	}

	// A public method declared in a non-exported/non-public class (e.g. the List.of
	// result type java.util.ImmutableCollections$ListN) cannot be invoked reflectively;
	// re-resolve it to the same method on an accessible superclass or interface of the
	// RECEIVER class (List.size() instead of ImmutableCollections$ListN.size()). The walk
	// starts at the receiver, not the declaring class: HashMap's entry iterator gets
	// hasNext from HashMap$HashIterator, which implements nothing -- Iterator is on the
	// receiver class (as Clojure's Reflector searches).
	private static @Nullable Method accessibleMethod(Class<?> receiver, Method method) {
		if (method.trySetAccessible()) {
			return method;
		}
		for (Class<?> c = receiver; c != null; c = c.getSuperclass()) {
			Method onInterface = accessibleOnInterfaces(c, method);
			if (onInterface != null) {
				return onInterface;
			}
			if (c != method.getDeclaringClass()) {
				Method declared = accessibleDeclaration(c, method);
				if (declared != null) {
					return declared;
				}
			}
		}
		return null;
	}

	private static @Nullable Method accessibleOnInterfaces(Class<?> cls, Method method) {
		for (Class<?> iface : cls.getInterfaces()) {
			Method declared = accessibleDeclaration(iface, method);
			if (declared != null) {
				return declared;
			}
			Method nested = accessibleOnInterfaces(iface, method);
			if (nested != null) {
				return nested;
			}
		}
		return null;
	}

	// The instance methods of a name the interfaces of a class declare over a parameter
	// list the candidates lack, added to them; an interface's static ones are no member
	// of the class.
	private static void addImplemented(Class<?> cls, String name, List<Member> candidates) {
		for (Class<?> iface : cls.getInterfaces()) {
			for (Method method : iface.getMethods()) {
				if (method.getName().equals(name) && !Modifier.isStatic(method.getModifiers())
						&& lacks(candidates, method) && method.trySetAccessible()) {
					candidates.add(new Member(method));
				}
			}
			addImplemented(iface, name, candidates);
		}
	}

	private static boolean lacks(List<Member> candidates, Method method) {
		for (Member candidate : candidates) {
			if (Arrays.equals(candidate.executable().getParameterTypes(), method.getParameterTypes())) {
				return false;
			}
		}
		return true;
	}

	/**
	 * The other accessible declarations of an instance method a class has: what the
	 * class, its superclasses and the interfaces of each answer under the method's name
	 * and parameter types, the classes' first. An invocation of any of them on an
	 * instance of the class runs the code the method's does.
	 * @param receiver the class of the instance
	 * @param method a public instance method the class has
	 * @return the declarations, each once
	 */
	public static List<Method> declarations(Class<?> receiver, Method method) {
		java.util.LinkedHashSet<Method> found = new java.util.LinkedHashSet<>();
		for (Class<?> c = receiver; c != null; c = c.getSuperclass()) {
			declaration(c, method, found);
		}
		for (Class<?> c = receiver; c != null; c = c.getSuperclass()) {
			onInterfaces(c, method, found);
		}
		found.remove(method);
		return List.copyOf(found);
	}

	private static void onInterfaces(Class<?> cls, Method method, java.util.Set<Method> found) {
		for (Class<?> iface : cls.getInterfaces()) {
			declaration(iface, method, found);
			onInterfaces(iface, method, found);
		}
	}

	private static void declaration(Class<?> cls, Method method, java.util.Set<Method> found) {
		Method declared = accessibleDeclaration(cls, method);
		if (declared != null && !Modifier.isStatic(declared.getModifiers())) {
			found.add(declared);
		}
	}

	private static @Nullable Method accessibleDeclaration(Class<?> cls, Method method) {
		try {
			Method declared = cls.getMethod(method.getName(), method.getParameterTypes());
			return declared.trySetAccessible() ? declared : null;
		}
		catch (NoSuchMethodException ex) {
			return null;
		}
	}

}
