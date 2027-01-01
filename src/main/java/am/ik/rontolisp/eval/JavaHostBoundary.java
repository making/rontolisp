package am.ik.rontolisp.eval;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

import am.ik.rontolisp.compiler.BoundaryType;
import am.ik.rontolisp.compiler.WitExportDirective;
import am.ik.rontolisp.compiler.WitImportDirective;
import am.ik.rontolisp.compiler.WitSource;
import am.ik.rontolisp.compiler.WitTypeMapper;
import am.ik.rontolisp.java.Java;
import am.ik.rontolisp.java.JavaBoundary;
import am.ik.rontolisp.java.JavaWitSkeleton;
import am.ik.rontolisp.reader.LispReadException;
import org.jspecify.annotations.Nullable;

/**
 * The host boundary the Java lowering consults while a program lowers
 * ({@code @WitImport}, {@code @WitExport}), over the compiler's own front end:
 * {@link WitImportDirective#describe} for an interface's members and
 * {@link WitExportDirective#describe} for a world's exports, read through the one WIT
 * reader every directive reads with ({@link WitFiles}). So a member a Java interface
 * names is the member the emitted {@code rontolisp:wit-import} binds, under the same
 * name, an export a Java method implements the one the emitted
 * {@code rontolisp:wit-export} checks, and no WIT is read in a dialect of its own.
 */
public final class JavaHostBoundary implements JavaBoundary {

	private final @Nullable SourceLoader loader;

	private final boolean hostImports;

	private final boolean component;

	private final boolean reactor;

	private final boolean hostLogs;

	private final boolean oneThread;

	private final boolean interpreter;

	private final boolean overlapped;

	private final boolean prefersSizeOverSpeed;

	private final boolean commandServes;

	private final boolean reportsLocations;

	private final @Nullable String entry;

	/**
	 * A boundary reading through a loader.
	 * @param loader where the WIT is read from, or {@code null} for none
	 * @param hostImports whether the target is a WASM backend, whose host provides every
	 * imported interface
	 * @param component whether that backend's output is a component
	 * @param reactor whether that output is a reactor ({@code --no-wasi} or
	 * {@code --no-gc}), a component or a core module
	 * @param hostLogs whether the build hands the program's log records to its host's log
	 * @param entry the file the program starts at, whose directory every later pass
	 * resolves a directive's path against, or {@code null} for none
	 */
	public JavaHostBoundary(@Nullable SourceLoader loader, boolean hostImports, boolean component, boolean reactor,
			boolean hostLogs, @Nullable String entry) {
		this(loader, hostImports, component, reactor, hostLogs, false, false, false, true, false, entry);
	}

	/**
	 * A boundary reading through a loader, for a target that may run the program on one
	 * thread.
	 * @param loader where the WIT is read from, or {@code null} for none
	 * @param hostImports whether the target is a WASM backend
	 * @param component whether that backend's output is a component
	 * @param reactor whether that output is a reactor
	 * @param hostLogs whether the build hands the program's log records to its host's log
	 * @param oneThread whether the module runs the program on one thread
	 * ({@code --optimize=closed})
	 * @param entry the file the program starts at, or {@code null} for none
	 */
	public JavaHostBoundary(@Nullable SourceLoader loader, boolean hostImports, boolean component, boolean reactor,
			boolean hostLogs, boolean oneThread, @Nullable String entry) {
		this(loader, hostImports, component, reactor, hostLogs, oneThread, false, false, true, false, entry);
	}

	/**
	 * A boundary reading through a loader, for a target with its level's choices.
	 * @param loader where the WIT is read from, or {@code null} for none
	 * @param hostImports whether the target is a WASM backend
	 * @param component whether that backend's output is a component
	 * @param reactor whether that output is a reactor
	 * @param hostLogs whether the build hands the program's log records to its host's log
	 * @param oneThread whether the module runs the program on one thread
	 * ({@code --optimize=closed})
	 * @param overlapped whether the host's calls of the module overlap
	 * ({@code --reentrant})
	 * @param prefersSizeOverSpeed whether the level prefers size over speed
	 * @param commandServes whether a program run as a command can take a request
	 * @param reportsLocations whether an uncaught exception is reported with where it was
	 * raised ({@code --report-locations})
	 * @param entry the file the program starts at, or {@code null} for none
	 */
	public JavaHostBoundary(@Nullable SourceLoader loader, boolean hostImports, boolean component, boolean reactor,
			boolean hostLogs, boolean oneThread, boolean overlapped, boolean prefersSizeOverSpeed,
			boolean commandServes, boolean reportsLocations, @Nullable String entry) {
		this(loader, hostImports, component, reactor, hostLogs, oneThread, overlapped, prefersSizeOverSpeed,
				commandServes, reportsLocations, entry, false);
	}

	/**
	 * A boundary reading through a loader, for a target with its level's choices, on the
	 * interpreter or on a compiled target.
	 * @param loader where the WIT is read from, or {@code null} for none
	 * @param hostImports whether the target is a WASM backend
	 * @param component whether that backend's output is a component
	 * @param reactor whether that output is a reactor
	 * @param hostLogs whether the build hands the program's log records to its host's log
	 * @param oneThread whether the module runs the program on one thread
	 * @param overlapped whether the host's calls of the module overlap
	 * @param prefersSizeOverSpeed whether the level prefers size over speed
	 * @param commandServes whether a program run as a command can take a request
	 * @param reportsLocations whether an uncaught exception is reported with where it was
	 * raised
	 * @param entry the file the program starts at, or {@code null} for none
	 * @param interpreter whether the interpreter evaluates the program
	 */
	public JavaHostBoundary(@Nullable SourceLoader loader, boolean hostImports, boolean component, boolean reactor,
			boolean hostLogs, boolean oneThread, boolean overlapped, boolean prefersSizeOverSpeed,
			boolean commandServes, boolean reportsLocations, @Nullable String entry, boolean interpreter) {
		this.loader = loader;
		this.hostImports = hostImports;
		this.component = component;
		this.reactor = reactor;
		this.hostLogs = hostLogs;
		this.oneThread = oneThread;
		this.overlapped = overlapped;
		this.prefersSizeOverSpeed = prefersSizeOverSpeed;
		this.commandServes = commandServes;
		this.reportsLocations = reportsLocations;
		this.entry = entry;
		this.interpreter = interpreter;
	}

	/**
	 * The skeleton of a Java program implementing a WIT world ({@code --scaffold-wit}),
	 * the WIT read from the file system as a program's {@code @WitExport} reads it, so
	 * the file passes the check the compiler then makes.
	 * @param witFile the WIT file, as the command line names it
	 * @param wit the WIT as the generated annotations name it: relative to the generated
	 * file
	 * @param entry the generated file, or {@code null} when it is printed
	 * @param world the world's name
	 * @param className the class's name
	 * @param docs the WIT's {@code ///} lines ({@link Java#scaffoldWit})
	 * @param skipped told the refusal of each item left out
	 * @return the Java source
	 * @throws LispReadException when the WIT cannot be read or holds no such world
	 */
	public static String scaffold(String witFile, String wit, @Nullable String entry, String world, String className,
			Map<String, List<String>> docs, Consumer<String> skipped) {
		JavaWitSkeleton made = Java.scaffoldWit(
				new JavaHostBoundary(SourceLoader.fileSystem(), true, true, false, false, entry), wit, List.of(witFile),
				world, className, docs);
		made.skipped().forEach(skipped);
		return made.source();
	}

	@Override
	public boolean hostImports() {
		return this.hostImports;
	}

	@Override
	public boolean component() {
		return this.component;
	}

	@Override
	public boolean reactorModule() {
		return this.reactor && !this.component;
	}

	@Override
	public boolean reportsUncaught() {
		return !this.reactor;
	}

	@Override
	public boolean hostLogs() {
		return this.hostLogs;
	}

	@Override
	public boolean interpreter() {
		return this.interpreter;
	}

	@Override
	public boolean hostNamesZone() {
		return !this.reactor;
	}

	@Override
	public boolean oneThread() {
		return this.oneThread;
	}

	@Override
	public boolean overlapped() {
		return this.overlapped;
	}

	@Override
	public boolean prefersSizeOverSpeed() {
		return this.prefersSizeOverSpeed;
	}

	@Override
	public boolean commandServes() {
		return this.commandServes;
	}

	@Override
	public boolean reportsLocations() {
		return this.reportsLocations;
	}

	@Override
	public @Nullable WitInterface importInterface(String wit, List<String> paths, String iface) {
		WitSource source = read(wit, paths);
		if (source == null) {
			return null;
		}
		String path = source.path();
		WitImportDirective.Description described;
		try {
			described = WitImportDirective.describe(new WitImportDirective.Directive(path,
					iface.toLowerCase(Locale.ROOT), null, null, WitImportDirective.FieldStyle.CAMEL), source);
		}
		catch (UnsupportedOperationException ex) {
			throw new LispReadException(String.valueOf(ex.getMessage()));
		}
		List<Function> members = new ArrayList<>();
		for (WitImportDirective.Member member : described.members()) {
			List<Param> params = new ArrayList<>();
			for (WitTypeMapper.Param param : member.params()) {
				params.add(new Param(param.name(), Objects.requireNonNull(type(param.shape()))));
			}
			members.add(new Function(member.name(), kind(member), member.resource(), member.function(),
					List.copyOf(params), type(member.result()), member.async(), member.at()));
		}
		return new WitInterface(described.id(), path, List.copyOf(members), described.used());
	}

	@Override
	public @Nullable WitWorld exportWorld(String wit, List<String> paths, String world) {
		return world(wit, paths, world, false);
	}

	@Override
	public @Nullable WitWorld outlineWorld(String wit, List<String> paths, String world) {
		return world(wit, paths, world, true);
	}

	private @Nullable WitWorld world(String wit, List<String> paths, String world, boolean outline) {
		WitSource source = read(wit, paths);
		if (source == null) {
			return null;
		}
		WitExportDirective.Directive directive = new WitExportDirective.Directive(source.path(), world);
		WitExportDirective.WorldDescription described;
		try {
			described = outline ? WitExportDirective.outline(directive, source)
					: WitExportDirective.describe(directive, source);
		}
		catch (UnsupportedOperationException ex) {
			throw new LispReadException(String.valueOf(ex.getMessage()));
		}
		List<Export> exports = new ArrayList<>();
		for (WitExportDirective.Export export : described.exports()) {
			boolean canonical = false;
			List<Param> params = new ArrayList<>();
			for (WitTypeMapper.Param param : export.params()) {
				canonical |= !flat(param.shape());
				params.add(new Param(param.name(), Objects.requireNonNull(type(param.shape()))));
			}
			WitTypeMapper.Shape result = export.result();
			canonical |= result != null && !flat(result);
			Kind kind = export.resource() == null ? Kind.FUNCTION : switch (export.kind()) {
				case CONSTRUCTOR -> Kind.CONSTRUCTOR;
				case STATIC -> Kind.STATIC;
				case PLAIN -> Kind.METHOD;
			};
			exports.add(new Export(export.name(), export.iface(), export.key(), List.copyOf(params), type(result),
					export.async(), export.at(), canonical, kind, export.resource(), export.function(),
					export.member()));
		}
		List<Resource> resources = new ArrayList<>();
		for (WitExportDirective.Resource resource : described.resources()) {
			resources.add(new Resource(resource.name(), resource.iface(), resource.key(), resource.at()));
		}
		return new WitWorld(described.name(), source.path(), List.copyOf(exports), described.imports(),
				described.refused(), List.copyOf(resources));
	}

	// Whether a described type is one the flat boundary carries: the directive describes
	// such a one as the primitive it resolves to, and any other whole, as the WIT spells
	// it -- so an export of a type that is not flat is one its lowering makes canonical.
	private static boolean flat(WitTypeMapper.Shape shape) {
		return BoundaryType.forWitName(shape.wit()) != null;
	}

	/**
	 * The WIT the first of the paths that names a file or a directory holds, shown as the
	 * directive the lowering emits names it ({@link #directivePath}), or {@code null}
	 * when none does.
	 */
	private @Nullable WitSource read(String wit, List<String> paths) {
		SourceLoader files = this.loader;
		if (files == null) {
			throw new LispReadException("cannot read WIT " + wit + " (the program was read without files)");
		}
		String resolved = null;
		for (String path : paths) {
			if (WitFiles.exists(files, path)) {
				resolved = path;
				break;
			}
		}
		if (resolved == null) {
			return null;
		}
		try {
			return WitFiles.read(files, resolved).shownAs(directivePath(files, resolved));
		}
		catch (IOException ex) {
			throw new LispReadException("cannot read WIT " + wit + ": " + ex.getMessage());
		}
	}

	/**
	 * The path the emitted directive names a WIT by: every later pass resolves it against
	 * the entry's directory, so it is the path from there -- what a program's directive
	 * beside the WIT writes, and what a message names; a jar's entry is named by the
	 * jar's absolute path and the entry's in it ({@link WitFiles}). A host with no
	 * working directory (the playground) keeps the loader's own spelling, which it
	 * resolves no further.
	 */
	private String directivePath(SourceLoader files, String resolved) {
		if (files.workingDirectory() == null) {
			return resolved;
		}
		int entry = resolved.indexOf(WitFiles.ENTRY);
		if (entry >= 0) {
			// an entry of a jar, which lies where its repository keeps it, not beside the
			// program: the jar's absolute path, then the entry's in it
			return Path.of(resolved.substring(0, entry)).toAbsolutePath().normalize() + resolved.substring(entry);
		}
		Path wit = Path.of(resolved).toAbsolutePath().normalize();
		String directory = this.entry == null ? null : SourceLoader.parentDir(this.entry);
		try {
			return Path.of(directory == null ? "" : directory).toAbsolutePath().normalize().relativize(wit).toString();
		}
		catch (IllegalArgumentException ex) {
			// no path climbs from one root to another
			return wit.toString();
		}
	}

	private static Kind kind(WitImportDirective.Member member) {
		return switch (member.origin()) {
			case DROP -> Kind.DROP;
			case ASYNC_BUILTIN, TASK_RETURN -> Kind.BUILTIN;
			case FUNCTION -> switch (member.kind()) {
				case CONSTRUCTOR -> Kind.CONSTRUCTOR;
				case STATIC -> Kind.STATIC;
				case PLAIN -> member.resource() == null ? Kind.FUNCTION : Kind.METHOD;
			};
		};
	}

	/**
	 * A compiler shape as the Java lowering's type, every nested shape with it: the
	 * representation by name (the two enums spell the same members).
	 */
	static @Nullable Type type(WitTypeMapper.@Nullable Shape shape) {
		if (shape == null) {
			return null;
		}
		List<Part> parts = new ArrayList<>();
		for (WitTypeMapper.Part part : shape.parts()) {
			parts.add(new Part(part.label(), type(part.shape())));
		}
		return new Type(Rep.valueOf(shape.rep().name()), type(shape.element()), shape.wit(), type(shape.error()),
				List.copyOf(parts), shape.definition(), shape.borrow(), shape.home());
	}

}
