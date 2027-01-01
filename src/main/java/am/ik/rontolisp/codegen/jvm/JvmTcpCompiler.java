package am.ik.rontolisp.codegen.jvm;

import java.lang.classfile.constantpool.MethodRefEntry;
import java.util.List;

import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispLayout;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;

import org.jspecify.annotations.Nullable;

/**
 * Compiles the {@code rontolisp:tcp-connect} / {@code tcp-listen} / {@code tcp-accept} /
 * {@code tcp-local-port} / {@code tls-connect} built-ins. Each evaluates its arguments
 * and calls the matching {@code _tcp*}/{@code _tlsConnect} runtime helper emitted by
 * {@link JvmSocketRuntimeBuilder}; the returned value is a {@code Long} stream handle
 * indexing the shared {@code _streams} table, so the standard stream built-ins
 * ({@code read-line}, {@code write-line}, {@code read-byte}, {@code write-byte},
 * {@code close}) work on it directly.
 */
final class JvmTcpCompiler {

	private JvmTcpCompiler() {
	}

	static void compile(String member, LispCons cons, JvmLispCompiler.Ctx ctx, String className) {
		List<LispVal> args = cons.toList();
		switch (member) {
			case LispNames.TCP_CONNECT -> {
				requireArgs(member, args, 2, 2);
				JvmExprCompiler.compileExpr(args.get(1), ctx, className);
				JvmExprCompiler.compileExpr(args.get(2), ctx, className);
				invoke(ctx, ctx.tcpConnectHelper, member);
				wrapStream(ctx, className, LispLayout.Kinds.SOCKET);
			}
			case LispNames.TLS_CONNECT -> {
				// (tls-connect host port) or (tls-connect host port :insecure value):
				// like open's :direction, the option keyword must be a literal; the
				// value is a runtime expression (non-nil skips verification).
				int given = args.size() - 1;
				if (given != 2 && given != 4) {
					throw new UnsupportedOperationException(member + " expects 2 or 4 arguments, got " + given);
				}
				JvmExprCompiler.compileExpr(args.get(1), ctx, className);
				JvmExprCompiler.compileExpr(args.get(2), ctx, className);
				if (given == 4) {
					if (!(args.get(3) instanceof LispSymbol option) || !option.isKeyword()
							|| !":INSECURE".equals(option.name())) {
						throw new UnsupportedOperationException(
								member + " expects :insecure, got: " + args.get(3).print());
					}
					JvmExprCompiler.compileExpr(args.get(4), ctx, className);
				}
				else {
					ctx.body.aconst_null();
				}
				invoke(ctx, ctx.tlsConnectHelper, member);
				wrapStream(ctx, className, LispLayout.Kinds.SOCKET);
			}
			case LispNames.TLS_UPGRADE -> {
				// (tls-upgrade stream host) or (tls-upgrade stream host :insecure
				// value): the tls-connect option shape over an existing socket handle.
				int given = args.size() - 1;
				if (given != 2 && given != 4) {
					throw new UnsupportedOperationException(member + " expects 2 or 4 arguments, got " + given);
				}
				compileStreamArg(args.get(1), ctx, className);
				JvmExprCompiler.compileExpr(args.get(2), ctx, className);
				if (given == 4) {
					if (!(args.get(3) instanceof LispSymbol option) || !option.isKeyword()
							|| !":INSECURE".equals(option.name())) {
						throw new UnsupportedOperationException(
								member + " expects :insecure, got: " + args.get(3).print());
					}
					JvmExprCompiler.compileExpr(args.get(4), ctx, className);
				}
				else {
					ctx.body.aconst_null();
				}
				invoke(ctx, ctx.tlsUpgradeHelper, member);
				wrapStream(ctx, className, LispLayout.Kinds.SOCKET);
			}
			case LispNames.TLS_LISTEN -> {
				requireArgs(member, args, 3, 4);
				JvmExprCompiler.compileExpr(args.get(1), ctx, className);
				JvmExprCompiler.compileExpr(args.get(2), ctx, className);
				JvmExprCompiler.compileExpr(args.get(3), ctx, className);
				if (args.size() == 5) {
					JvmExprCompiler.compileExpr(args.get(4), ctx, className);
				}
				else {
					ctx.body.aconst_null();
				}
				invoke(ctx, ctx.tlsListenHelper, member);
				wrapStream(ctx, className, LispLayout.Kinds.SOCKET_SERVER);
			}
			case LispNames.TLS_LISTEN_P12 -> {
				requireArgs(member, args, 3, 4);
				JvmExprCompiler.compileExpr(args.get(1), ctx, className);
				JvmExprCompiler.compileExpr(args.get(2), ctx, className);
				JvmExprCompiler.compileExpr(args.get(3), ctx, className);
				if (args.size() == 5) {
					JvmExprCompiler.compileExpr(args.get(4), ctx, className);
				}
				else {
					ctx.body.aconst_null();
				}
				invoke(ctx, ctx.tlsListenP12Helper, member);
				wrapStream(ctx, className, LispLayout.Kinds.SOCKET_SERVER);
			}
			case LispNames.TCP_LISTEN -> {
				requireArgs(member, args, 1, 2);
				JvmExprCompiler.compileExpr(args.get(1), ctx, className);
				if (args.size() == 3) {
					JvmExprCompiler.compileExpr(args.get(2), ctx, className);
				}
				else {
					ctx.body.aconst_null();
				}
				invoke(ctx, ctx.tcpListenHelper, member);
				wrapStream(ctx, className, LispLayout.Kinds.SOCKET_SERVER);
			}
			case LispNames.TCP_ACCEPT -> {
				requireArgs(member, args, 1, 1);
				compileStreamArg(args.get(1), ctx, className);
				invoke(ctx, ctx.tcpAcceptHelper, member);
				wrapStream(ctx, className, LispLayout.Kinds.SOCKET);
			}
			case LispNames.TCP_LOCAL_PORT -> {
				requireArgs(member, args, 1, 1);
				compileStreamArg(args.get(1), ctx, className);
				invoke(ctx, ctx.tcpLocalPortHelper, member);
			}
			case LispNames.TCP_LOCAL_ADDRESS -> {
				requireArgs(member, args, 1, 1);
				compileStreamArg(args.get(1), ctx, className);
				invoke(ctx, ctx.tcpLocalAddressHelper, member);
			}
			case LispNames.TCP_PEER_ADDRESS -> {
				requireArgs(member, args, 1, 1);
				compileStreamArg(args.get(1), ctx, className);
				invoke(ctx, ctx.tcpPeerAddressHelper, member);
			}
			case LispNames.TCP_PEER_PORT -> {
				requireArgs(member, args, 1, 1);
				compileStreamArg(args.get(1), ctx, className);
				invoke(ctx, ctx.tcpPeerPortHelper, member);
			}
			case LispNames.TCP_SET_TIMEOUT -> {
				requireArgs(member, args, 2, 2);
				compileStreamArg(args.get(1), ctx, className);
				JvmExprCompiler.compileExpr(args.get(2), ctx, className);
				invoke(ctx, ctx.tcpSetTimeoutHelper, member);
			}
			case LispNames.TCP_READ_SOME_INTERNAL -> {
				// (%tcp-read-some socket octets start end wait): _tcpReadSome,
				// emitted with the socket group the name gates.
				requireArgs(member, args, 5, 5);
				compileStreamArg(args.get(1), ctx, className);
				for (int i = 2; i <= 5; i++) {
					JvmExprCompiler.compileExpr(args.get(i), ctx, className);
				}
				invoke(ctx, ctx.tcpConnectHelper == null ? null : ctx.cp.methodRef(ctx.cp.classEntry(className),
						JvmSocketRuntimeBuilder.TCP_READ_SOME_METHOD, JvmSocketRuntimeBuilder.TCP_READ_SOME_DESC),
						member);
			}
			case LispNames.TCP_SOCKET_INTERNAL -> {
				// (%tcp-socket host port): _tcpSocket, emitted with the socket group
				// the name gates.
				requireArgs(member, args, 2, 2);
				JvmExprCompiler.compileExpr(args.get(1), ctx, className);
				JvmExprCompiler.compileExpr(args.get(2), ctx, className);
				invoke(ctx,
						ctx.tcpConnectHelper == null ? null : ctx.cp.methodRef(ctx.cp.classEntry(className),
								JvmSocketRuntimeBuilder.TCP_SOCKET_METHOD, JvmSocketRuntimeBuilder.TCP_SOCKET_DESC),
						member);
				wrapStream(ctx, className, LispLayout.Kinds.SOCKET);
			}
			case LispNames.TCP_CONNECT_SOCKET_INTERNAL -> {
				// (%tcp-connect-socket socket host port millis): _tcpConnectSocket,
				// which answers the socket's handle; the stream value is the one given.
				requireArgs(member, args, 4, 4);
				compileStreamArg(args.get(1), ctx, className);
				for (int i = 2; i <= 4; i++) {
					JvmExprCompiler.compileExpr(args.get(i), ctx, className);
				}
				invoke(ctx,
						ctx.tcpConnectHelper == null ? null
								: ctx.cp.methodRef(ctx.cp.classEntry(className),
										JvmSocketRuntimeBuilder.TCP_CONNECT_SOCKET_METHOD,
										JvmSocketRuntimeBuilder.TCP_CONNECT_SOCKET_DESC),
						member);
				wrapStream(ctx, className, LispLayout.Kinds.SOCKET);
			}
			case LispNames.TCP_SHUTDOWN_INTERNAL -> {
				// (%tcp-shutdown socket output): _tcpShutdown, which answers nil.
				requireArgs(member, args, 2, 2);
				compileStreamArg(args.get(1), ctx, className);
				JvmExprCompiler.compileExpr(args.get(2), ctx, className);
				invoke(ctx,
						ctx.tcpConnectHelper == null ? null : ctx.cp.methodRef(ctx.cp.classEntry(className),
								JvmSocketRuntimeBuilder.TCP_SHUTDOWN_METHOD, JvmSocketRuntimeBuilder.TCP_SHUTDOWN_DESC),
						member);
			}
			case LispNames.TCP_OPTION_INTERNAL -> {
				// (%tcp-option socket option value): _tcpOption, which answers nil.
				requireArgs(member, args, 3, 3);
				compileStreamArg(args.get(1), ctx, className);
				JvmExprCompiler.compileExpr(args.get(2), ctx, className);
				JvmExprCompiler.compileExpr(args.get(3), ctx, className);
				invoke(ctx,
						ctx.tcpConnectHelper == null ? null : ctx.cp.methodRef(ctx.cp.classEntry(className),
								JvmSocketRuntimeBuilder.TCP_OPTION_METHOD, JvmSocketRuntimeBuilder.TCP_OPTION_DESC),
						member);
			}
			case LispNames.TCP_PENDING_INTERNAL -> {
				// (%tcp-pending x): _tcpPending, emitted where the program names it.
				requireArgs(member, args, 1, 1);
				compileStreamArg(args.get(1), ctx, className);
				invoke(ctx,
						ctx.tcpConnectHelper == null ? null : ctx.cp.methodRef(ctx.cp.classEntry(className),
								JvmSocketRuntimeBuilder.TCP_PENDING_METHOD, JvmSocketRuntimeBuilder.TCP_PENDING_DESC),
						member);
			}
			default -> throw new UnsupportedOperationException("Unknown tcp built-in: " + member);
		}
	}

	/**
	 * Compiles a socket-op argument that is an existing STREAM: the value is resolved
	 * down to the raw handle the {@code _tcp*} helpers index the table with.
	 */
	private static void compileStreamArg(LispVal arg, JvmLispCompiler.Ctx ctx, String className) {
		JvmExprCompiler.compileExpr(
				java.util.Objects.requireNonNull(JvmStringStreamCompiler.streamDesignator(ctx, arg)), ctx, className);
	}

	/** Wraps the handle a socket CONSTRUCTOR just produced into the stream value. */
	private static void wrapStream(JvmLispCompiler.Ctx ctx, String className, String kind) {
		if (ctx.usesStreamValues) {
			JvmObjCompiler.emitWrapStream(ctx, className, kind);
		}
	}

	private static void requireArgs(String member, List<LispVal> args, int min, int max) {
		int given = args.size() - 1;
		if (given < min || given > max) {
			String expected = (min == max) ? String.valueOf(min) : min + " or " + max;
			throw new UnsupportedOperationException(member + " expects " + expected + " arguments, got " + given);
		}
	}

	private static void invoke(JvmLispCompiler.Ctx ctx, @Nullable MethodRefEntry helper, String member) {
		if (helper == null) {
			throw new IllegalStateException(member + " helper method was not emitted");
		}
		ctx.body.invokestatic(helper);
	}

}
