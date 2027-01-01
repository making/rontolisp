package am.ik.rontolisp.codegen.jvm;

import java.lang.classfile.TypeKind;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.MethodRefEntry;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.util.ArrayList;
import java.util.List;

import am.ik.jvm.AccessFlag;
import am.ik.jvm.ConstantPool;
import am.ik.jvm.MethodCode;
import am.ik.rontolisp.LispNames;
import am.ik.rontolisp.compiler.OperandTypes;
import org.jspecify.annotations.Nullable;

/**
 * Builds the JVM bytecode for the TCP/TLS socket runtime used by the
 * {@code rontolisp:tcp-connect} / {@code tcp-listen} / {@code tcp-accept} /
 * {@code tcp-local-port} / {@code tls-connect} built-ins. A socket handle is a
 * {@code Long} indexing the same static {@code _streams} table as file streams
 * ({@link JvmIoRuntimeBuilder}); the entry is the raw {@code java.net.Socket} (or
 * {@code java.net.ServerSocket} for a listener; an {@code SSLSocket} for
 * {@code tls-connect} -- a plain {@code Socket} subclass, so no extra branches), and the
 * stream built-ins dispatch on it: {@code _writeLine}/{@code _readLineStream}/
 * {@code _writeString}/{@code _readChar} call the {@code _sockWriteLine}/
 * {@code _sockReadLine}/{@code _sockWriteString}/{@code _sockReadChar} helpers here (each
 * read takes from the socket's input, {@code _sockIn}: a buffer of what has come, the
 * travelling {@code RontoSocketInput} the interpreter reads through too),
 * {@code _readByte}/{@code _writeByte} branch to the socket's input/output, and
 * {@code _closeStream} closes the socket through {@code _sockClose}. Writes go to a
 * per-socket output buffer ({@code _sockOut}) flushed before every host read,
 * {@code listen}, accept and connect on ANY socket ({@code RontoSocketInput},
 * {@code _sockFlushAll}), by {@code force-output}, by {@code close} and on every way out
 * of the program ({@link JvmFlushStreamsBuilder}) -- the interpreter's
 * {@code SocketSupport} buffer. All methods are emitted only when the program uses a tcp
 * or tls built-in.
 *
 * <p>
 * Every helper checks its arguments before it acts, with the interpreter's words: a host,
 * path or password that is no string, a port outside {@code (INTEGER 0 65535)} and a
 * deadline outside {@code (OR NULL (INTEGER 0))} are the operator's type-error
 * ({@code _sockStr}, {@code _sockPort}, {@code _sockMs}); a handle naming no open entry
 * of the kind the operator takes is its {@code OP expects a ... handle} error
 * ({@code _sockEntry}). A host exception reaches the program only from the host's own
 * work -- a refused connection, a bad keystore -- and as the interpreter's
 * {@code OP: cannot ... H:P: <JDK message>} {@code simple-error}
 * ({@code emitHostFailure}).
 */
final class JvmSocketRuntimeBuilder {

	/**
	 * A socket-runtime method body ready to be emitted into the generated class, with the
	 * access flags it adds to {@code private static}.
	 */
	record SocketMethod(Utf8Entry name, Utf8Entry desc, MethodCode code, int extraFlags) {

		SocketMethod(Utf8Entry name, Utf8Entry desc, MethodCode code) {
			this(name, desc, code, 0);
		}

	}

	/**
	 * The emitted method bodies plus the constants {@link JvmIoRuntimeBuilder} needs to
	 * add the socket branches to the shared stream built-ins. {@code listenerClose} is
	 * the static close of a listener in a program that asks one for its connections
	 * ({@link #LISTENERS_CLASS}), else {@code null}.
	 */
	record SocketRuntime(List<SocketMethod> methods, ClassEntry socketClass, ClassEntry serverSocketClass,
			MethodRefEntry sockIn, MethodRefEntry sockOut, MethodRefEntry sockClose, MethodRefEntry serverSocketClose,
			@Nullable MethodRefEntry listenerClose, MethodRefEntry sockReadLine, MethodRefEntry sockWriteLine,
			MethodRefEntry sockWriteString, MethodRefEntry sockReadChar, MethodRefEntry sockReadByte,
			MethodRefEntry sockWriteByte, MethodRefEntry sockReadSeq, @Nullable MethodRefEntry sockReadLinePair,
			@Nullable MethodRefEntry sockPeekChar) {
	}

	static final String TCP_CONNECT_METHOD = "_tcpConnect";

	static final String TCP_CONNECT_DESC = "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";

	static final String TLS_CONNECT_METHOD = "_tlsConnect";

	static final String TLS_CONNECT_DESC = "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";

	static final String TLS_UPGRADE_METHOD = "_tlsUpgrade";

	static final String TLS_UPGRADE_DESC = "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";

	static final String TLS_LISTEN_METHOD = "_tlsListen";

	static final String TLS_LISTEN_DESC = "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";

	static final String TLS_LISTEN_P12_METHOD = "_tlsListenP12";

	static final String TLS_LISTEN_P12_DESC = "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";

	static final String TCP_LISTEN_METHOD = "_tcpListen";

	static final String TCP_LISTEN_DESC = "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";

	static final String TCP_ACCEPT_METHOD = "_tcpAccept";

	static final String TCP_ACCEPT_DESC = "(Ljava/lang/Object;)Ljava/lang/Object;";

	static final String TCP_LOCAL_PORT_METHOD = "_tcpLocalPort";

	static final String TCP_LOCAL_PORT_DESC = "(Ljava/lang/Object;)Ljava/lang/Object;";

	static final String TCP_LOCAL_ADDRESS_METHOD = "_tcpLocalAddress";

	static final String TCP_LOCAL_ADDRESS_DESC = "(Ljava/lang/Object;)Ljava/lang/Object;";

	static final String TCP_PEER_ADDRESS_METHOD = "_tcpPeerAddress";

	static final String TCP_PEER_ADDRESS_DESC = "(Ljava/lang/Object;)Ljava/lang/Object;";

	static final String TCP_PEER_PORT_METHOD = "_tcpPeerPort";

	static final String TCP_PEER_PORT_DESC = "(Ljava/lang/Object;)Ljava/lang/Object;";

	static final String TCP_SET_TIMEOUT_METHOD = "_tcpSetTimeout";

	static final String TCP_SET_TIMEOUT_DESC = "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";

	static final String TCP_READ_SOME_METHOD = "_tcpReadSome";

	static final String TCP_READ_SOME_DESC = "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";

	static final String TCP_SOCKET_METHOD = "_tcpSocket";

	static final String TCP_SOCKET_DESC = "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";

	static final String TCP_SHUTDOWN_METHOD = "_tcpShutdown";

	static final String TCP_SHUTDOWN_DESC = "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";

	static final String TCP_PENDING_METHOD = "_tcpPending";

	static final String TCP_PENDING_DESC = "(Ljava/lang/Object;)Ljava/lang/Object;";

	static final String TCP_OPTION_METHOD = "_tcpOption";

	static final String TCP_OPTION_DESC = "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";

	static final String TCP_CONNECT_SOCKET_METHOD = "_tcpConnectSocket";

	static final String TCP_CONNECT_SOCKET_DESC = "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";

	private static final String SOCK_READ_SEQ_METHOD = "_sockReadSeq";

	private static final String SOCK_READ_SEQ_DESC = "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";

	private static final String SOCK_READ_LINE_METHOD = "_sockReadLine";

	private static final String SOCK_READ_LINE_DESC = "(Ljava/lang/Object;)Ljava/lang/Object;";

	private static final String SOCK_READ_LINE_PAIR_METHOD = "_sockReadLinePair";

	private static final String SOCK_WRITE_LINE_METHOD = "_sockWriteLine";

	private static final String SOCK_WRITE_LINE_DESC = "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";

	private static final String SOCK_WRITE_STRING_METHOD = "_sockWriteString";

	private static final String SOCK_WRITE_STRING_DESC = "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";

	private static final String SOCK_READ_BYTE_METHOD = "_sockReadByte";

	private static final String SOCK_READ_BYTE_DESC = "(Ljava/lang/Object;)I";

	private static final String SOCK_WRITE_BYTE_METHOD = "_sockWriteByte";

	private static final String SOCK_WRITE_BYTE_DESC = "(Ljava/lang/Object;I)V";

	private static final String SOCK_READ_CHAR_METHOD = "_sockReadChar";

	private static final String SOCK_READ_CHAR_DESC = "(Ljava/lang/Object;)Ljava/lang/Object;";

	private static final String SOCK_PEEK_CHAR_METHOD = "_sockPeekChar";

	private static final String SOCK_ENTRY_METHOD = "_sockEntry";

	private static final String SOCK_ENTRY_DESC = "(Ljava/lang/Object;ILjava/lang/String;)Ljava/lang/Object;";

	private static final String SOCK_STR_METHOD = "_sockStr";

	private static final String SOCK_STR_DESC = "(Ljava/lang/Object;Ljava/lang/String;)Ljava/lang/String;";

	private static final String SOCK_PORT_METHOD = "_sockPort";

	private static final String SOCK_PORT_DESC = "(Ljava/lang/Object;Ljava/lang/String;)I";

	private static final String SOCK_MS_METHOD = "_sockMs";

	private static final String SOCK_MS_DESC = "(Ljava/lang/Object;)I";

	/** The static field holding every connected socket's output buffer, by socket. */
	static final String SOCK_BUFS_FIELD = "_sockBufs";

	static final String SOCK_BUFS_FIELD_DESC = "Ljava/util/Map;";

	private static final String SOCK_BUFS_METHOD = "_sockBufs";

	private static final String SOCK_BUFS_DESC = "()Ljava/util/Map;";

	private static final String SOCK_OUT_METHOD = "_sockOut";

	private static final String SOCK_OUT_DESC = "(Ljava/net/Socket;)Ljava/io/OutputStream;";

	private static final String SOCK_IN_METHOD = "_sockIn";

	private static final String SOCK_IN_DESC = "(Ljava/net/Socket;)Ljava/io/InputStream;";

	static final String SOCK_FLUSH_ALL_METHOD = "_sockFlushAll";

	static final String SOCK_FLUSH_ALL_DESC = "()V";

	private static final String SOCK_DETACH_METHOD = "_sockDetach";

	private static final String SOCK_CLOSE_METHOD = "_sockClose";

	private static final String SOCK_SOCKET_VOID_DESC = "(Ljava/net/Socket;)V";

	/** A connected socket's output buffer size: the interpreter's and the component's. */
	private static final int SOCK_BUFFER_SIZE = 8192;

	/** The travelling class a connected socket's input is read through. */
	static final String SOCKET_INPUT_CLASS = "am/ik/rontolisp/runtime/RontoSocketInput";

	/** The travelling class a socket is made and connected through. */
	static final String SOCKETS_CLASS = "am/ik/rontolisp/runtime/RontoSockets";

	/**
	 * The travelling class list of every program using sockets:
	 * {@code runtime.RontoSocketInput} and {@code runtime.RontoSockets}, the
	 * interpreter's too.
	 */
	static final List<String> RUNTIME_CLASS_FILES = List.of(SOCKET_INPUT_CLASS + ".class", SOCKETS_CLASS + ".class");

	/**
	 * The travelling class a listener is asked for a connection through, and then
	 * accepted from, limited and closed.
	 */
	static final String LISTENERS_CLASS = "am/ik/rontolisp/runtime/RontoListeners";

	/** What travels besides beside a program that names {@code %tcp-pending}. */
	static final List<String> LISTENERS_RUNTIME_CLASS_FILES = List.of(LISTENERS_CLASS + ".class");

	private static final String TLS_HANDSHAKE_METHOD = "_tlsHandshake";

	private static final String TLS_HANDSHAKE_DESC = "(Ljava/net/Socket;Ljava/lang/String;Ljava/lang/Object;)Ljava/net/Socket;";

	/** {@code _sockEntry}'s kinds: a connected socket. */
	private static final int SOCKET_KIND = 1;

	/** {@code _sockEntry}'s kinds: a listener. */
	private static final int LISTENER_KIND = 2;

	private final ConstantPool cp;

	private final FieldRefEntry streamsField;

	private final ClassEntry stringClass;

	private final ClassEntry longClass;

	private final MethodRefEntry longValueOf;

	private final MethodRefEntry longValue;

	private final MethodRefEntry stringLength;

	private final MethodRefEntry stringSubstring;

	private final MethodRefEntry stringConcat;

	private final ClassEntry socketClass;

	private final ClassEntry serverSocketClass;

	private final MethodRefEntry socketInit;

	private final ClassEntry sslSocketClass;

	private final MethodRefEntry sslContextGetInstance;

	private final MethodRefEntry sslContextInit;

	private final MethodRefEntry sslContextGetSocketFactory;

	private final MethodRefEntry sslSocketFactoryCreateOverSocket;

	private final MethodRefEntry tlsHandshakeRef;

	private final MethodRefEntry sslSocketGetSSLParameters;

	private final MethodRefEntry sslSocketSetSSLParameters;

	private final MethodRefEntry sslSocketStartHandshake;

	private final MethodRefEntry sslParametersSetEndpointIdAlg;

	private final ClassEntry trustManagerClass;

	private final ClassEntry thisClassRef;

	private final MethodRefEntry thisClassInit;

	private final StringEntry tlsStr;

	private final StringEntry httpsStr;

	private final StringEntry pkcs12Str;

	private final MethodRefEntry base64GetDecoder;

	private final MethodRefEntry base64Decode;

	private final ClassEntry byteArrayInputStreamClass;

	private final MethodRefEntry byteArrayInputStreamInit;

	private final MethodRefEntry keyStoreGetInstance;

	private final MethodRefEntry keyStoreLoad;

	private final ClassEntry fileInputStreamClass;

	private final MethodRefEntry fileInputStreamInit;

	private final MethodRefEntry fileInputStreamClose;

	private final MethodRefEntry kmfGetDefaultAlgorithm;

	private final MethodRefEntry kmfGetInstance;

	private final MethodRefEntry kmfInit;

	private final MethodRefEntry kmfGetKeyManagers;

	private final MethodRefEntry sslContextGetServerSocketFactory;

	private final MethodRefEntry serverSocketFactoryCreate;

	private final MethodRefEntry serverSocketFactoryCreateHost;

	private final MethodRefEntry stringToCharArray;

	private final MethodRefEntry serverSocketInitPort;

	private final MethodRefEntry serverSocketInitHost;

	private final MethodRefEntry inetGetByName;

	private final MethodRefEntry socketGetOutputStream;

	private final MethodRefEntry socketGetLocalPort;

	private final MethodRefEntry serverSocketGetLocalPort;

	private final MethodRefEntry socketGetLocalAddress;

	private final MethodRefEntry socketGetInetAddress;

	private final MethodRefEntry socketGetPort;

	private final MethodRefEntry socketSetSoTimeout;

	private final MethodRefEntry serverSocketGetInetAddress;

	private final MethodRefEntry inetGetHostAddress;

	private final MethodRefEntry serverSocketAccept;

	private final MethodRefEntry socketClose;

	private final FieldRefEntry sockBufsField;

	private final MethodRefEntry sockBufsRef;

	private final MethodRefEntry sockOutRef;

	private final MethodRefEntry sockInRef;

	private final MethodRefEntry sockFlushAllRef;

	private final MethodRefEntry sockDetachRef;

	private final MethodRefEntry sockCloseRef;

	private final MethodRefEntry serverSocketClose;

	private final MethodRefEntry inputStreamRead;

	private final MethodRefEntry outputStreamWriteBytes;

	private final ClassEntry baosClass;

	private final MethodRefEntry baosInit;

	private final MethodRefEntry baosWrite;

	private final MethodRefEntry baosToByteArray;

	private final ClassEntry stringClassRef;

	private final MethodRefEntry stringInitBytes;

	private final MethodRefEntry stringGetBytes;

	private final FieldRefEntry utf8Field;

	private final MethodRefEntry addStreamRef;

	private final MethodRefEntry sockReadLineRef;

	private final MethodRefEntry sockWriteLineRef;

	private final MethodRefEntry sockWriteStringRef;

	private final MethodRefEntry sockReadCharRef;

	private final StringEntry quoteStr;

	private final StringEntry newlineStr;

	/**
	 * {@code _strv}, minted only when the array runtime exists: a string reaching a
	 * socket write here can be a MUTABLE CHARACTER VECTOR (a subseq/copy-seq or
	 * flipped-producer result), and {@link #emitStripQuotes}'s {@code (String)} cast
	 * needs the rendered form. Without the array runtime no character vector can exist
	 * and the reference must not be minted -- the method it names is not emitted.
	 */
	private final @Nullable MethodRefEntry strvRef;

	/** {@link #LISTENERS_CLASS} where the program asks a listener, else {@code null}. */
	private final @Nullable ClassEntry listenersClass;

	private JvmSocketRuntimeBuilder(ConstantPool cp, ClassEntry thisClass, ClassEntry stringClass, ClassEntry longClass,
			MethodRefEntry longValueOf, MethodRefEntry longValue, MethodRefEntry stringLength,
			MethodRefEntry stringSubstring, MethodRefEntry stringConcat, boolean arrayRuntime, boolean asksListeners) {
		this.cp = cp;
		this.listenersClass = asksListeners ? cp.classEntry(LISTENERS_CLASS) : null;
		this.strvRef = arrayRuntime
				? cp.methodRef(thisClass, JvmArrayRuntimeBuilder.STRV, JvmArrayRuntimeBuilder.STRV_DESC) : null;
		this.stringClass = stringClass;
		this.longClass = longClass;
		this.longValueOf = longValueOf;
		this.longValue = longValue;
		this.stringLength = stringLength;
		this.stringSubstring = stringSubstring;
		this.stringConcat = stringConcat;
		this.streamsField = cp.fieldRef(thisClass, JvmIoRuntimeBuilder.STREAMS_FIELD, JvmIoRuntimeBuilder.STREAMS_DESC);
		this.socketClass = cp.classEntry("java/net/Socket");
		this.serverSocketClass = cp.classEntry("java/net/ServerSocket");
		this.socketInit = cp.methodRef(this.socketClass, "<init>", "(Ljava/lang/String;I)V");
		ClassEntry sslContextClass = cp.classEntry("javax/net/ssl/SSLContext");
		this.sslSocketClass = cp.classEntry("javax/net/ssl/SSLSocket");
		ClassEntry sslParametersClass = cp.classEntry("javax/net/ssl/SSLParameters");
		this.sslContextGetInstance = cp.methodRef(sslContextClass, "getInstance",
				"(Ljava/lang/String;)Ljavax/net/ssl/SSLContext;");
		this.sslContextInit = cp.methodRef(sslContextClass, "init",
				"([Ljavax/net/ssl/KeyManager;[Ljavax/net/ssl/TrustManager;Ljava/security/SecureRandom;)V");
		this.sslContextGetSocketFactory = cp.methodRef(sslContextClass, "getSocketFactory",
				"()Ljavax/net/ssl/SSLSocketFactory;");
		// The layered createSocket overload (_tlsHandshake's transport) is declared on
		// SSLSocketFactory, not on the javax.net.SocketFactory base.
		this.sslSocketFactoryCreateOverSocket = cp.methodRef(cp.classEntry("javax/net/ssl/SSLSocketFactory"),
				"createSocket", "(Ljava/net/Socket;Ljava/lang/String;IZ)Ljava/net/Socket;");
		this.tlsHandshakeRef = cp.methodRef(thisClass, TLS_HANDSHAKE_METHOD, TLS_HANDSHAKE_DESC);
		this.sslSocketGetSSLParameters = cp.methodRef(this.sslSocketClass, "getSSLParameters",
				"()Ljavax/net/ssl/SSLParameters;");
		this.sslSocketSetSSLParameters = cp.methodRef(this.sslSocketClass, "setSSLParameters",
				"(Ljavax/net/ssl/SSLParameters;)V");
		this.sslSocketStartHandshake = cp.methodRef(this.sslSocketClass, "startHandshake", "()V");
		this.sslParametersSetEndpointIdAlg = cp.methodRef(sslParametersClass, "setEndpointIdentificationAlgorithm",
				"(Ljava/lang/String;)V");
		this.trustManagerClass = cp.classEntry("javax/net/ssl/TrustManager");
		this.thisClassRef = thisClass;
		this.thisClassInit = cp.methodRef(thisClass, "<init>", "()V");
		this.tlsStr = cp.stringEntry("TLS");
		this.httpsStr = cp.stringEntry("HTTPS");
		this.pkcs12Str = cp.stringEntry("PKCS12");
		ClassEntry base64Class = cp.classEntry("java/util/Base64");
		ClassEntry base64DecoderClass = cp.classEntry("java/util/Base64$Decoder");
		this.base64GetDecoder = cp.methodRef(base64Class, "getDecoder", "()Ljava/util/Base64$Decoder;");
		this.base64Decode = cp.methodRef(base64DecoderClass, "decode", "(Ljava/lang/String;)[B");
		this.byteArrayInputStreamClass = cp.classEntry("java/io/ByteArrayInputStream");
		this.byteArrayInputStreamInit = cp.methodRef(this.byteArrayInputStreamClass, "<init>", "([B)V");
		ClassEntry keyStoreClass = cp.classEntry("java/security/KeyStore");
		this.keyStoreGetInstance = cp.methodRef(keyStoreClass, "getInstance",
				"(Ljava/lang/String;)Ljava/security/KeyStore;");
		this.keyStoreLoad = cp.methodRef(keyStoreClass, "load", "(Ljava/io/InputStream;[C)V");
		this.fileInputStreamClass = cp.classEntry("java/io/FileInputStream");
		this.fileInputStreamInit = cp.methodRef(this.fileInputStreamClass, "<init>", "(Ljava/lang/String;)V");
		this.fileInputStreamClose = cp.methodRef(this.fileInputStreamClass, "close", "()V");
		ClassEntry kmfClass = cp.classEntry("javax/net/ssl/KeyManagerFactory");
		this.kmfGetDefaultAlgorithm = cp.methodRef(kmfClass, "getDefaultAlgorithm", "()Ljava/lang/String;");
		this.kmfGetInstance = cp.methodRef(kmfClass, "getInstance",
				"(Ljava/lang/String;)Ljavax/net/ssl/KeyManagerFactory;");
		this.kmfInit = cp.methodRef(kmfClass, "init", "(Ljava/security/KeyStore;[C)V");
		this.kmfGetKeyManagers = cp.methodRef(kmfClass, "getKeyManagers", "()[Ljavax/net/ssl/KeyManager;");
		this.sslContextGetServerSocketFactory = cp.methodRef(sslContextClass, "getServerSocketFactory",
				"()Ljavax/net/ssl/SSLServerSocketFactory;");
		ClassEntry serverSocketFactoryClass = cp.classEntry("javax/net/ServerSocketFactory");
		this.serverSocketFactoryCreate = cp.methodRef(serverSocketFactoryClass, "createServerSocket",
				"(II)Ljava/net/ServerSocket;");
		this.serverSocketFactoryCreateHost = cp.methodRef(serverSocketFactoryClass, "createServerSocket",
				"(IILjava/net/InetAddress;)Ljava/net/ServerSocket;");
		this.stringToCharArray = cp.methodRef(stringClass, "toCharArray", "()[C");
		this.serverSocketInitPort = cp.methodRef(this.serverSocketClass, "<init>", "(I)V");
		this.serverSocketInitHost = cp.methodRef(this.serverSocketClass, "<init>", "(IILjava/net/InetAddress;)V");
		ClassEntry inetAddressClass = cp.classEntry("java/net/InetAddress");
		this.inetGetByName = cp.methodRef(inetAddressClass, "getByName", "(Ljava/lang/String;)Ljava/net/InetAddress;");
		this.socketGetOutputStream = cp.methodRef(this.socketClass, "getOutputStream", "()Ljava/io/OutputStream;");
		this.socketGetLocalPort = cp.methodRef(this.socketClass, "getLocalPort", "()I");
		this.serverSocketGetLocalPort = cp.methodRef(this.serverSocketClass, "getLocalPort", "()I");
		this.socketGetLocalAddress = cp.methodRef(this.socketClass, "getLocalAddress", "()Ljava/net/InetAddress;");
		this.socketGetInetAddress = cp.methodRef(this.socketClass, "getInetAddress", "()Ljava/net/InetAddress;");
		this.socketGetPort = cp.methodRef(this.socketClass, "getPort", "()I");
		this.socketSetSoTimeout = cp.methodRef(this.socketClass, "setSoTimeout", "(I)V");
		this.serverSocketGetInetAddress = cp.methodRef(this.serverSocketClass, "getInetAddress",
				"()Ljava/net/InetAddress;");
		this.inetGetHostAddress = cp.methodRef(inetAddressClass, "getHostAddress", "()Ljava/lang/String;");
		this.serverSocketAccept = cp.methodRef(this.serverSocketClass, "accept", "()Ljava/net/Socket;");
		this.socketClose = cp.methodRef(this.socketClass, "close", "()V");
		this.sockBufsField = cp.fieldRef(thisClass, SOCK_BUFS_FIELD, SOCK_BUFS_FIELD_DESC);
		this.sockBufsRef = cp.methodRef(thisClass, SOCK_BUFS_METHOD, SOCK_BUFS_DESC);
		this.sockOutRef = cp.methodRef(thisClass, SOCK_OUT_METHOD, SOCK_OUT_DESC);
		this.sockInRef = cp.methodRef(thisClass, SOCK_IN_METHOD, SOCK_IN_DESC);
		this.sockFlushAllRef = cp.methodRef(thisClass, SOCK_FLUSH_ALL_METHOD, SOCK_FLUSH_ALL_DESC);
		this.sockDetachRef = cp.methodRef(thisClass, SOCK_DETACH_METHOD, SOCK_SOCKET_VOID_DESC);
		this.sockCloseRef = cp.methodRef(thisClass, SOCK_CLOSE_METHOD, SOCK_SOCKET_VOID_DESC);
		this.serverSocketClose = cp.methodRef(this.serverSocketClass, "close", "()V");
		ClassEntry inputStreamClass = cp.classEntry("java/io/InputStream");
		this.inputStreamRead = cp.methodRef(inputStreamClass, "read", "()I");
		ClassEntry outputStreamClass = cp.classEntry("java/io/OutputStream");
		this.outputStreamWriteBytes = cp.methodRef(outputStreamClass, "write", "([B)V");
		this.baosClass = cp.classEntry("java/io/ByteArrayOutputStream");
		this.baosInit = cp.methodRef(this.baosClass, "<init>", "()V");
		this.baosWrite = cp.methodRef(this.baosClass, "write", "(I)V");
		this.baosToByteArray = cp.methodRef(this.baosClass, "toByteArray", "()[B");
		this.stringClassRef = stringClass;
		this.stringInitBytes = cp.methodRef(stringClass, "<init>", "([BIILjava/nio/charset/Charset;)V");
		this.stringGetBytes = cp.methodRef(stringClass, "getBytes", "(Ljava/nio/charset/Charset;)[B");
		ClassEntry standardCharsetsClass = cp.classEntry("java/nio/charset/StandardCharsets");
		this.utf8Field = cp.fieldRef(standardCharsetsClass, "UTF_8", "Ljava/nio/charset/Charset;");
		// The stream table's ONE allocator, emitted by JvmIoRuntimeBuilder
		// (synchronized):
		// every socket constructor here registers its socket through it.
		this.addStreamRef = cp.methodRef(thisClass, JvmIoRuntimeBuilder.ADD_STREAM_METHOD,
				JvmIoRuntimeBuilder.ADD_STREAM_DESC);
		this.sockReadLineRef = cp.methodRef(thisClass, SOCK_READ_LINE_METHOD, SOCK_READ_LINE_DESC);
		this.sockWriteLineRef = cp.methodRef(thisClass, SOCK_WRITE_LINE_METHOD, SOCK_WRITE_LINE_DESC);
		this.sockWriteStringRef = cp.methodRef(thisClass, SOCK_WRITE_STRING_METHOD, SOCK_WRITE_STRING_DESC);
		this.sockReadCharRef = cp.methodRef(thisClass, SOCK_READ_CHAR_METHOD, SOCK_READ_CHAR_DESC);
		this.quoteStr = cp.stringEntry("\"");
		this.newlineStr = cp.stringEntry("\n");
	}

	static SocketRuntime build(ConstantPool cp, ClassEntry thisClass, ClassEntry stringClass, ClassEntry longClass,
			MethodRefEntry longValueOf, MethodRefEntry longValue, MethodRefEntry stringLength,
			MethodRefEntry stringSubstring, MethodRefEntry stringConcat, boolean arrayRuntime, boolean readLinePairs,
			boolean peekChars, boolean asksListeners) {
		JvmSocketRuntimeBuilder builder = new JvmSocketRuntimeBuilder(cp, thisClass, stringClass, longClass,
				longValueOf, longValue, stringLength, stringSubstring, stringConcat, arrayRuntime, asksListeners);
		List<SocketMethod> methods = new ArrayList<>();
		methods.add(new SocketMethod(cp.utf8Entry(TCP_CONNECT_METHOD), cp.utf8Entry(TCP_CONNECT_DESC),
				builder.buildTcpConnect()));
		methods.add(new SocketMethod(cp.utf8Entry(TLS_CONNECT_METHOD), cp.utf8Entry(TLS_CONNECT_DESC),
				builder.buildTlsConnect()));
		methods.add(new SocketMethod(cp.utf8Entry(TLS_UPGRADE_METHOD), cp.utf8Entry(TLS_UPGRADE_DESC),
				builder.buildTlsUpgrade()));
		methods.add(new SocketMethod(cp.utf8Entry(TLS_HANDSHAKE_METHOD), cp.utf8Entry(TLS_HANDSHAKE_DESC),
				builder.buildTlsHandshake()));
		methods.add(new SocketMethod(cp.utf8Entry(TLS_LISTEN_METHOD), cp.utf8Entry(TLS_LISTEN_DESC),
				builder.buildTlsListen()));
		methods.add(new SocketMethod(cp.utf8Entry(TLS_LISTEN_P12_METHOD), cp.utf8Entry(TLS_LISTEN_P12_DESC),
				builder.buildTlsListenP12()));
		methods.add(new SocketMethod(cp.utf8Entry(TCP_LISTEN_METHOD), cp.utf8Entry(TCP_LISTEN_DESC),
				builder.buildTcpListen()));
		methods.add(new SocketMethod(cp.utf8Entry(TCP_ACCEPT_METHOD), cp.utf8Entry(TCP_ACCEPT_DESC),
				builder.buildTcpAccept()));
		methods.add(new SocketMethod(cp.utf8Entry(TCP_LOCAL_PORT_METHOD), cp.utf8Entry(TCP_LOCAL_PORT_DESC),
				builder.buildTcpLocalPort()));
		methods.add(new SocketMethod(cp.utf8Entry(TCP_LOCAL_ADDRESS_METHOD), cp.utf8Entry(TCP_LOCAL_ADDRESS_DESC),
				builder.buildTcpLocalAddress()));
		methods.add(new SocketMethod(cp.utf8Entry(TCP_PEER_ADDRESS_METHOD), cp.utf8Entry(TCP_PEER_ADDRESS_DESC),
				builder.buildTcpPeerAddress()));
		methods.add(new SocketMethod(cp.utf8Entry(TCP_PEER_PORT_METHOD), cp.utf8Entry(TCP_PEER_PORT_DESC),
				builder.buildTcpPeerPort()));
		methods.add(new SocketMethod(cp.utf8Entry(TCP_SET_TIMEOUT_METHOD), cp.utf8Entry(TCP_SET_TIMEOUT_DESC),
				builder.buildTcpSetTimeout()));
		methods.add(new SocketMethod(cp.utf8Entry(TCP_READ_SOME_METHOD), cp.utf8Entry(TCP_READ_SOME_DESC),
				builder.buildTcpReadSome()));
		methods.add(new SocketMethod(cp.utf8Entry(SOCK_READ_SEQ_METHOD), cp.utf8Entry(SOCK_READ_SEQ_DESC),
				builder.buildSockReadSeq()));
		methods.add(new SocketMethod(cp.utf8Entry(TCP_SOCKET_METHOD), cp.utf8Entry(TCP_SOCKET_DESC),
				builder.buildTcpSocket()));
		methods.add(new SocketMethod(cp.utf8Entry(TCP_CONNECT_SOCKET_METHOD), cp.utf8Entry(TCP_CONNECT_SOCKET_DESC),
				builder.buildTcpConnectSocket()));
		methods.add(new SocketMethod(cp.utf8Entry(TCP_SHUTDOWN_METHOD), cp.utf8Entry(TCP_SHUTDOWN_DESC),
				builder.buildTcpShutdown()));
		methods.add(new SocketMethod(cp.utf8Entry(TCP_OPTION_METHOD), cp.utf8Entry(TCP_OPTION_DESC),
				builder.buildTcpOption()));
		methods.add(new SocketMethod(cp.utf8Entry(SOCK_ENTRY_METHOD), cp.utf8Entry(SOCK_ENTRY_DESC),
				builder.buildSockEntry()));
		methods
			.add(new SocketMethod(cp.utf8Entry(SOCK_STR_METHOD), cp.utf8Entry(SOCK_STR_DESC), builder.buildSockStr()));
		methods.add(new SocketMethod(cp.utf8Entry(SOCK_PORT_METHOD), cp.utf8Entry(SOCK_PORT_DESC),
				builder.buildSockPort()));
		methods.add(new SocketMethod(cp.utf8Entry(SOCK_MS_METHOD), cp.utf8Entry(SOCK_MS_DESC), builder.buildSockMs()));
		methods.add(new SocketMethod(cp.utf8Entry(SOCK_BUFS_METHOD), cp.utf8Entry(SOCK_BUFS_DESC),
				builder.buildSockBufs(), AccessFlag.ACC_SYNCHRONIZED));
		methods
			.add(new SocketMethod(cp.utf8Entry(SOCK_OUT_METHOD), cp.utf8Entry(SOCK_OUT_DESC), builder.buildSockOut()));
		methods.add(new SocketMethod(cp.utf8Entry(SOCK_IN_METHOD), cp.utf8Entry(SOCK_IN_DESC), builder.buildSockIn()));
		methods.add(new SocketMethod(cp.utf8Entry(SOCK_FLUSH_ALL_METHOD), cp.utf8Entry(SOCK_FLUSH_ALL_DESC),
				builder.buildSockFlushAll()));
		methods.add(new SocketMethod(cp.utf8Entry(SOCK_DETACH_METHOD), cp.utf8Entry(SOCK_SOCKET_VOID_DESC),
				builder.buildSockDetach()));
		methods.add(new SocketMethod(cp.utf8Entry(SOCK_CLOSE_METHOD), cp.utf8Entry(SOCK_SOCKET_VOID_DESC),
				builder.buildSockClose()));
		methods.add(new SocketMethod(cp.utf8Entry(SOCK_READ_LINE_METHOD), cp.utf8Entry(SOCK_READ_LINE_DESC),
				builder.buildSockReadLine(false)));
		methods.add(new SocketMethod(cp.utf8Entry(SOCK_WRITE_LINE_METHOD), cp.utf8Entry(SOCK_WRITE_LINE_DESC),
				builder.buildSockWriteLine()));
		methods.add(new SocketMethod(cp.utf8Entry(SOCK_WRITE_STRING_METHOD), cp.utf8Entry(SOCK_WRITE_STRING_DESC),
				builder.buildSockWriteString()));
		methods.add(new SocketMethod(cp.utf8Entry(SOCK_READ_CHAR_METHOD), cp.utf8Entry(SOCK_READ_CHAR_DESC),
				builder.buildSockReadChar(false)));
		methods.add(new SocketMethod(cp.utf8Entry(SOCK_READ_BYTE_METHOD), cp.utf8Entry(SOCK_READ_BYTE_DESC),
				builder.buildSockReadByte()));
		methods.add(new SocketMethod(cp.utf8Entry(SOCK_WRITE_BYTE_METHOD), cp.utf8Entry(SOCK_WRITE_BYTE_DESC),
				builder.buildSockWriteByte()));
		// _readLinePair's socket arm, only where the stream runtime emits that helper.
		MethodRefEntry sockReadLinePair = null;
		if (readLinePairs) {
			methods.add(new SocketMethod(cp.utf8Entry(SOCK_READ_LINE_PAIR_METHOD), cp.utf8Entry(SOCK_READ_LINE_DESC),
					builder.buildSockReadLine(true)));
			sockReadLinePair = cp.methodRef(thisClass, SOCK_READ_LINE_PAIR_METHOD, SOCK_READ_LINE_DESC);
		}
		// _peekChar's socket arm, only where the program can peek.
		MethodRefEntry sockPeekChar = null;
		if (peekChars) {
			methods.add(new SocketMethod(cp.utf8Entry(SOCK_PEEK_CHAR_METHOD), cp.utf8Entry(SOCK_READ_CHAR_DESC),
					builder.buildSockReadChar(true)));
			sockPeekChar = cp.methodRef(thisClass, SOCK_PEEK_CHAR_METHOD, SOCK_READ_CHAR_DESC);
		}
		MethodRefEntry listenerClose = null;
		if (builder.listenersClass != null) {
			methods.add(new SocketMethod(cp.utf8Entry(TCP_PENDING_METHOD), cp.utf8Entry(TCP_PENDING_DESC),
					builder.buildTcpPending(builder.listenersClass)));
			listenerClose = cp.methodRef(builder.listenersClass, "close", "(Ljava/net/ServerSocket;)V");
		}
		return new SocketRuntime(methods, builder.socketClass, builder.serverSocketClass, builder.sockInRef,
				builder.sockOutRef, builder.sockCloseRef, builder.serverSocketClose, listenerClose,
				builder.sockReadLineRef, builder.sockWriteLineRef, builder.sockWriteStringRef, builder.sockReadCharRef,
				cp.methodRef(thisClass, SOCK_READ_BYTE_METHOD, SOCK_READ_BYTE_DESC),
				cp.methodRef(thisClass, SOCK_WRITE_BYTE_METHOD, SOCK_WRITE_BYTE_DESC),
				cp.methodRef(thisClass, SOCK_READ_SEQ_METHOD, SOCK_READ_SEQ_DESC), sockReadLinePair, sockPeekChar);
	}

	/**
	 * {@code _tcpConnect(Object host, Object port) -> Long handle}. Strips the
	 * surrounding quotes from the host string, opens a blocking {@code Socket} and stores
	 * it in the stream table.
	 */
	private MethodCode buildTcpConnect() {
		// Slots: 0=host, 1=port, 2=h (String), 3=p (int)
		MethodCode code = new MethodCode();
		emitCheckedString(code, 0, 2, LispNames.TCP_CONNECT);
		emitCheckedPort(code, 1, LispNames.TCP_CONNECT);
		code.istore(3);
		// _sockFlushAll(); try { return addStream(new Socket(h, p)); }
		// catch (IOException e) { ... }
		code.invokestatic(this.sockFlushAllRef);
		MethodCode.Label tryStart = code.newBoundLabel();
		code.new_(this.socketClass);
		code.dup();
		code.aload(2);
		code.iload(3);
		code.invokespecial(this.socketInit);
		code.invokestatic(this.addStreamRef);
		MethodCode.Label tryEnd = code.newBoundLabel();
		code.areturn();
		emitHostFailure(code, tryStart, tryEnd, 7, false, c -> {
			c.ldc(this.cp.stringEntry("tcp-connect: cannot connect to "));
			emitHostPort(c, 2, 3, false);
		});
		return code;
	}

	/**
	 * {@code _tlsConnect(Object host, Object port, Object insecure) -> Long handle}.
	 * {@code tcp-connect} plus {@link #buildTlsHandshake}'s handshake (the interpreter's
	 * {@code SocketSupport.connectTls}): opens a blocking {@code Socket}, runs the
	 * handshake under a read deadline of
	 * {@link LispNames#TLS_CONNECT_HANDSHAKE_TIMEOUT_MS} (the caller has no handle to set
	 * one on first), clears the deadline and stores the {@code SSLSocket} in the stream
	 * table. A failure closes the socket it opened before signalling.
	 */
	private MethodCode buildTlsConnect() {
		// Slots: 0=host, 1=port, 2=insecure, 3=h (String), 4=sock (Socket or null),
		// 5=tls (Socket), 6=p (int), 7/8=the handler's exception and text
		MethodCode code = new MethodCode();
		emitCheckedString(code, 0, 3, LispNames.TLS_CONNECT);
		emitCheckedPort(code, 1, LispNames.TLS_CONNECT);
		code.istore(6);
		code.invokestatic(this.sockFlushAllRef);
		code.aconst_null();
		code.astore(4);
		MethodCode.Label tryStart = code.newBoundLabel();
		// sock = new Socket(h, p); sock.setSoTimeout(DEADLINE);
		code.new_(this.socketClass);
		code.dup();
		code.aload(3);
		code.iload(6);
		code.invokespecial(this.socketInit);
		code.astore(4);
		code.aload(4);
		code.loadConstant(LispNames.TLS_CONNECT_HANDSHAKE_TIMEOUT_MS);
		code.invokevirtual(this.socketSetSoTimeout);
		// tls = _tlsHandshake(sock, h, insecure); sock.setSoTimeout(0);
		code.aload(4);
		code.aload(3);
		code.aload(2);
		code.invokestatic(this.tlsHandshakeRef);
		code.astore(5);
		code.aload(4);
		code.iconst_0();
		code.invokevirtual(this.socketSetSoTimeout);
		code.aload(5);
		code.invokestatic(this.addStreamRef);
		MethodCode.Label tryEnd = code.newBoundLabel();
		code.areturn();
		emitHostFailure(code, tryStart, tryEnd, 7, true, c -> {
			// if (sock != null) try { sock.close(); } catch (IOException ignored) {}
			MethodCode.Label closed = c.newLabel();
			c.aload(4);
			c.ifnull(closed);
			MethodCode.Label closeStart = c.newBoundLabel();
			c.aload(4);
			c.invokevirtual(this.socketClose);
			MethodCode.Label closeEnd = c.newBoundLabel();
			c.goto_(closed);
			MethodCode.Label closeFailed = c.newBoundLabel();
			c.pop();
			c.labelBinding(closed);
			c.exceptionCatch(closeStart, closeEnd, closeFailed, this.cp.classEntry("java/io/IOException"));
			c.ldc(this.cp.stringEntry("tls-connect: cannot connect to "));
			emitHostPort(c, 3, 6, false);
		});
		return code;
	}

	/**
	 * {@code _tlsUpgrade(Object handle, Object host, Object insecure) -> Long handle}.
	 * Wraps an ALREADY-CONNECTED socket entry in TLS as a client (the substrate of the
	 * {@code cl+ssl} shim's {@code make-ssl-client-stream}) through
	 * {@link #buildTlsHandshake}; the handshake waits as long as the socket's read
	 * deadline ({@code tcp-set-timeout}) allows. The wrapping {@code SSLSocket} is stored
	 * as a NEW stream-table entry (a plain {@code Socket} subclass, so every socket
	 * branch of the stream built-ins works on it unchanged).
	 */
	private MethodCode buildTlsUpgrade() {
		// Slots: 0=handle, 1=host, 2=insecure, 3=h (String), 4=sock (Socket),
		// 7/8=the handler's exception and text
		MethodCode code = new MethodCode();
		// sock = the connected socket the handle names; then h = the host
		emitCheckedEntry(code, 0, SOCKET_KIND, LispNames.TLS_UPGRADE + " expects a connected socket handle");
		code.checkcast(this.socketClass);
		code.astore(4);
		emitCheckedString(code, 1, 3, LispNames.TLS_UPGRADE);
		MethodCode.Label tryStart = code.newBoundLabel();
		// _sockDetach(sock): the plain socket's buffered bytes go out before the
		// handshake, and the SSLSocket writes through a buffer of its own.
		code.aload(4);
		code.invokestatic(this.sockDetachRef);
		code.aload(4);
		code.aload(3);
		code.aload(2);
		code.invokestatic(this.tlsHandshakeRef);
		code.invokestatic(this.addStreamRef);
		MethodCode.Label tryEnd = code.newBoundLabel();
		code.areturn();
		emitHostFailure(code, tryStart, tryEnd, 7, true, c -> {
			c.ldc(this.cp.stringEntry("tls-upgrade: cannot upgrade the stream to TLS against "));
			c.aload(3);
			c.invokevirtual(this.stringConcat);
			c.ldc(this.cp.stringEntry(": "));
			c.invokevirtual(this.stringConcat);
		});
		return code;
	}

	/**
	 * {@code _tlsHandshake(Socket sock, String host, Object insecure) -> Socket}: the
	 * client handshake {@link #buildTlsConnect} and {@link #buildTlsUpgrade} share (the
	 * interpreter's {@code SocketSupport.handshake}); a host exception propagates to the
	 * caller's handler. A fresh {@code SSLContext} per call (so the
	 * {@code javax.net.ssl.trustStore} system properties are re-read on every
	 * connection); a {@code null} (nil) {@code insecure} verifies against the JDK default
	 * trust store with HTTPS-style endpoint identification, non-nil skips both by
	 * installing the generated program class itself as a trust-all
	 * {@code X509TrustManager} (see the interface/methods emitted by
	 * {@code JvmLispCompiler} when {@code tls-connect} or {@code tls-upgrade} is used).
	 * The transport is {@code SSLSocketFactory.createSocket(sock, host, sock.getPort(),
	 * true)}, so closing the answer closes {@code sock}.
	 */
	private MethodCode buildTlsHandshake() {
		// Slots: 0=sock (Socket), 1=host (String), 2=insecure, 3=tls (SSLSocket),
		// 4=params
		MethodCode code = new MethodCode();
		// SSLContext ctx = SSLContext.getInstance("TLS");
		// ctx.init(null, insecure != null ? new TrustManager[]{new Prog()} : null,
		// null);
		code.ldc(this.tlsStr);
		code.invokestatic(this.sslContextGetInstance);
		code.dup();
		code.aconst_null();
		code.aload(2);
		MethodCode.Label ifSecure = code.newLabel();
		code.ifnull(ifSecure);
		code.iconst_1();
		code.anewarray(this.trustManagerClass);
		code.dup();
		code.iconst_0();
		code.new_(this.thisClassRef);
		code.dup();
		code.invokespecial(this.thisClassInit);
		code.aastore();
		MethodCode.Label gotoInit = code.newLabel();
		code.goto_(gotoInit);
		code.labelBinding(ifSecure);
		code.aconst_null();
		code.labelBinding(gotoInit);
		code.aconst_null();
		code.invokevirtual(this.sslContextInit);
		// tls = (SSLSocket) ctx.getSocketFactory().createSocket(sock, host,
		// sock.getPort(), true)
		code.invokevirtual(this.sslContextGetSocketFactory);
		code.aload(0);
		code.aload(1);
		code.aload(0);
		code.invokevirtual(this.socketGetPort);
		code.iconst_1();
		code.invokevirtual(this.sslSocketFactoryCreateOverSocket);
		code.checkcast(this.sslSocketClass);
		code.astore(3);
		// endpoint identification only on the verifying path:
		// if (insecure == null) { params = tls.getSSLParameters();
		// params.setEndpointIdentificationAlgorithm("HTTPS");
		// tls.setSSLParameters(params); }
		code.aload(2);
		MethodCode.Label ifInsecure = code.newLabel();
		code.ifnonnull(ifInsecure);
		code.aload(3);
		code.invokevirtual(this.sslSocketGetSSLParameters);
		code.astore(4);
		code.aload(4);
		code.ldc(this.httpsStr);
		code.invokevirtual(this.sslParametersSetEndpointIdAlg);
		code.aload(3);
		code.aload(4);
		code.invokevirtual(this.sslSocketSetSSLParameters);
		code.labelBinding(ifInsecure);
		// tls.startHandshake(); return tls;
		code.aload(3);
		code.invokevirtual(this.sslSocketStartHandshake);
		code.aload(3);
		code.areturn();
		return code;
	}

	/**
	 * {@code _tlsListen(Object keystore, Object password, Object port, Object host) ->
	 * Long handle}. Loads the PKCS12 keystore, builds an {@code SSLContext} over its key
	 * managers and binds a TLS server socket (a {@code ServerSocket} subclass, so
	 * {@code _tcpAccept}/{@code _tcpLocalPort}/{@code _closeStream} work on the entry
	 * unchanged); a {@code null} host (nil) binds all interfaces. An accepted socket
	 * performs its TLS handshake lazily on the first read/write.
	 */
	private MethodCode buildTlsListen() {
		// Slots: 0=keystore, 1=password, 2=port, 3=host, 4=path (String),
		// 5=pw (String, then char[]), 6=store (KeyStore), 7=in (FileInputStream),
		// 8=kms (KeyManager[]), 9=ctx (SSLContext), 10=factory, 11=p (int),
		// 12=h (String, null for every interface)
		MethodCode code = new MethodCode();
		emitListenArgs(code, LispNames.TLS_LISTEN);
		MethodCode.Label tryStart = code.newBoundLabel();
		// pw = pw.toCharArray()
		code.aload(5);
		code.invokevirtual(this.stringToCharArray);
		code.astore(5);
		// store = KeyStore.getInstance("PKCS12");
		code.ldc(this.pkcs12Str);
		code.invokestatic(this.keyStoreGetInstance);
		code.astore(6);
		// in = new FileInputStream(path); store.load(in, pw); in.close();
		code.new_(this.fileInputStreamClass);
		code.dup();
		code.aload(4);
		code.invokespecial(this.fileInputStreamInit);
		code.astore(7);
		code.aload(6);
		code.aload(7);
		code.aload(5);
		code.invokevirtual(this.keyStoreLoad);
		code.aload(7);
		code.invokevirtual(this.fileInputStreamClose);
		emitKmfToServerSocket(code);
		emitListenFailure(code, tryStart, "tls-listen: cannot listen on ", 12, 11, 13, true);
		return code;
	}

	/**
	 * {@code _tlsListenP12(Object base64, Object password, Object port, Object host) ->
	 * Long handle}. The shape the {@code tls-listen-pem} compile-time inliner rewrites
	 * to: Base64-decodes the embedded PKCS12 keystore, loads it from a {@code
	 * ByteArrayInputStream} and otherwise behaves exactly like {@link #buildTlsListen}
	 * (same {@code SSLContext}/server-socket tail).
	 */
	private MethodCode buildTlsListenP12() {
		// Slots: 0=base64, 1=password, 2=port, 3=host, 4=b64 (String),
		// 5=pw (String, then char[]), 6=store (KeyStore), 7=in (ByteArrayInputStream),
		// 8=kms, 9=ctx, 10=factory, 11=p (int), 12=h (String, null for every interface)
		MethodCode code = new MethodCode();
		// Reported as TLS-LISTEN-PEM: the operator the compile path rewrites into this
		// one
		emitListenArgs(code, LispNames.TLS_LISTEN_PEM);
		MethodCode.Label tryStart = code.newBoundLabel();
		// pw = pw.toCharArray()
		code.aload(5);
		code.invokevirtual(this.stringToCharArray);
		code.astore(5);
		// store = KeyStore.getInstance("PKCS12");
		code.ldc(this.pkcs12Str);
		code.invokestatic(this.keyStoreGetInstance);
		code.astore(6);
		// in = new ByteArrayInputStream(Base64.getDecoder().decode(b64));
		code.new_(this.byteArrayInputStreamClass);
		code.dup();
		code.invokestatic(this.base64GetDecoder);
		code.aload(4);
		code.invokevirtual(this.base64Decode);
		code.invokespecial(this.byteArrayInputStreamInit);
		code.astore(7);
		// store.load(in, pw);
		code.aload(6);
		code.aload(7);
		code.aload(5);
		code.invokevirtual(this.keyStoreLoad);
		emitKmfToServerSocket(code);
		emitListenFailure(code, tryStart, "tls-listen-pem: cannot listen on ", 12, 11, 13, true);
		return code;
	}

	/**
	 * Emits the shared tail of {@link #buildTlsListen} / {@link #buildTlsListenP12}:
	 * given slot 5 = the password {@code char[]}, slot 6 = the loaded {@code KeyStore},
	 * slot 11 = the checked port and slot 12 = the host {@code String} (null = all
	 * interfaces), builds the {@code SSLContext} over the keystore's key managers and
	 * binds the TLS server socket, storing it in the stream table.
	 */
	private void emitKmfToServerSocket(MethodCode code) {
		// kms = KeyManagerFactory.getInstance(getDefaultAlgorithm()) initialized with
		// (store, pw)
		code.invokestatic(this.kmfGetDefaultAlgorithm);
		code.invokestatic(this.kmfGetInstance);
		code.dup();
		code.aload(6);
		code.aload(5);
		code.invokevirtual(this.kmfInit);
		code.invokevirtual(this.kmfGetKeyManagers);
		code.astore(8);
		// ctx = SSLContext.getInstance("TLS"); ctx.init(kms, null, null);
		code.ldc(this.tlsStr);
		code.invokestatic(this.sslContextGetInstance);
		code.astore(9);
		code.aload(9);
		code.aload(8);
		code.aconst_null();
		code.aconst_null();
		code.invokevirtual(this.sslContextInit);
		// factory = ctx.getServerSocketFactory();
		code.aload(9);
		code.invokevirtual(this.sslContextGetServerSocketFactory);
		code.astore(10);
		code.aload(12);
		MethodCode.Label ifHost = code.newLabel();
		code.ifnonnull(ifHost);
		// factory.createServerSocket(p, 50)
		code.aload(10);
		code.iload(11);
		code.loadConstant(50);
		code.invokevirtual(this.serverSocketFactoryCreate);
		code.invokestatic(this.addStreamRef);
		code.areturn();
		code.labelBinding(ifHost);
		// factory.createServerSocket(p, 50, InetAddress.getByName(h))
		code.aload(10);
		code.iload(11);
		code.loadConstant(50);
		code.aload(12);
		code.invokestatic(this.inetGetByName);
		code.invokevirtual(this.serverSocketFactoryCreateHost);
		code.invokestatic(this.addStreamRef);
		code.areturn();
	}

	/**
	 * {@code _tcpListen(Object port, Object host) -> Long handle}. Binds a
	 * {@code ServerSocket} on the port (0 picks an ephemeral port); a {@code null} host
	 * (nil) binds all interfaces.
	 */
	private MethodCode buildTcpListen() {
		// Slots: 0=port, 1=host, 2=p (int), 3=h (String)
		MethodCode code = new MethodCode();
		emitCheckedPort(code, 0, LispNames.TCP_LISTEN);
		code.istore(2);
		code.aconst_null();
		code.astore(3);
		MethodCode.Label tryStart = code.newBoundLabel();
		code.aload(1);
		MethodCode.Label ifHost = code.newLabel();
		code.ifnonnull(ifHost);
		// new ServerSocket(p)
		code.new_(this.serverSocketClass);
		code.dup();
		code.iload(2);
		code.invokespecial(this.serverSocketInitPort);
		code.invokestatic(this.addStreamRef);
		code.areturn();
		code.labelBinding(ifHost);
		// new ServerSocket(p, 50, InetAddress.getByName(h))
		emitCheckedString(code, 1, 3, LispNames.TCP_LISTEN);
		code.new_(this.serverSocketClass);
		code.dup();
		code.iload(2);
		code.loadConstant(50);
		code.aload(3);
		code.invokestatic(this.inetGetByName);
		code.invokespecial(this.serverSocketInitHost);
		code.invokestatic(this.addStreamRef);
		code.areturn();
		emitListenFailure(code, tryStart, "tcp-listen: cannot listen on ", 3, 2, 4, false);
		return code;
	}

	/**
	 * {@code _tcpAccept(Object handle) -> Long handle}. Blocks in
	 * {@code ServerSocket.accept()} and stores the accepted socket in the stream table.
	 */
	private MethodCode buildTcpAccept() {
		MethodCode code = new MethodCode();
		emitCheckedEntry(code, 0, LISTENER_KIND, LispNames.TCP_ACCEPT + " expects a listener handle");
		code.checkcast(this.serverSocketClass);
		code.invokestatic(this.sockFlushAllRef);
		MethodCode.Label tryStart = code.newBoundLabel();
		if (this.listenersClass != null) {
			code.invokestatic(
					this.cp.methodRef(this.listenersClass, "accept", "(Ljava/net/ServerSocket;)Ljava/net/Socket;"));
		}
		else {
			code.invokevirtual(this.serverSocketAccept);
		}
		code.invokestatic(this.addStreamRef);
		MethodCode.Label tryEnd = code.newBoundLabel();
		code.areturn();
		emitHostFailure(code, tryStart, tryEnd, 1, false, c -> c.ldc(this.cp.stringEntry("tcp-accept: ")));
		return code;
	}

	/**
	 * {@code _tcpPending(Object x) -> Long}: {@code rontolisp::%tcp-pending}, 1 where an
	 * accept of the listener {@code x} names would answer at once, 0 where it would wait,
	 * {@code null} for anything else ({@code RontoListeners.pending}).
	 */
	private MethodCode buildTcpPending(ClassEntry listenersClass) {
		MethodCode code = new MethodCode();
		code.invokestatic(this.sockFlushAllRef);
		code.aload(0);
		code.getstatic(this.streamsField);
		code.invokestatic(this.cp.methodRef(listenersClass, "pending",
				"(Ljava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object;"));
		code.areturn();
		return code;
	}

	/**
	 * {@code _tcpLocalPort(Object handle) -> Long}. Returns the local port of a listener
	 * or socket entry.
	 */
	private MethodCode buildTcpLocalPort() {
		// Slots: 0=handle, 1=entry
		MethodCode code = new MethodCode();
		emitCheckedEntry(code, 0, SOCKET_KIND | LISTENER_KIND,
				LispNames.TCP_LOCAL_PORT + " expects a socket or listener handle");
		code.astore(1);
		code.aload(1);
		code.instanceOf(this.serverSocketClass);
		MethodCode.Label ifSock = code.newLabel();
		code.ifeq(ifSock);
		code.aload(1);
		code.checkcast(this.serverSocketClass);
		code.invokevirtual(this.serverSocketGetLocalPort);
		emitBoxLong(code);
		code.areturn();
		code.labelBinding(ifSock);
		code.aload(1);
		code.checkcast(this.socketClass);
		code.invokevirtual(this.socketGetLocalPort);
		emitBoxLong(code);
		code.areturn();
		return code;
	}

	/**
	 * {@code _tcpSetTimeout(Object handle, Object ms) -> Object}. Sets the socket entry's
	 * read deadline, or the listener entry's accept deadline ({@code setSoTimeout}): a
	 * millisecond count ({@code _sockMs}), or {@code null} (nil) to clear it. Returns the
	 * {@code ms} argument.
	 */
	private MethodCode buildTcpSetTimeout() {
		// Slots: 0=handle, 1=ms, 2=entry, 3=millis (int), 4/5=the handler's exception and
		// text
		MethodCode code = new MethodCode();
		emitCheckedEntry(code, 0, SOCKET_KIND | LISTENER_KIND,
				LispNames.TCP_SET_TIMEOUT + " expects a socket or listener handle");
		code.astore(2);
		code.aload(1);
		code.invokestatic(this.cp.methodRef(this.thisClassRef, SOCK_MS_METHOD, SOCK_MS_DESC));
		code.istore(3);
		MethodCode.Label tryStart = code.newBoundLabel();
		code.aload(2);
		code.instanceOf(this.serverSocketClass);
		MethodCode.Label socket = code.newLabel();
		MethodCode.Label set = code.newLabel();
		code.ifeq(socket);
		code.aload(2);
		code.checkcast(this.serverSocketClass);
		code.iload(3);
		if (this.listenersClass != null) {
			code.invokestatic(this.cp.methodRef(this.listenersClass, "setTimeout", "(Ljava/net/ServerSocket;I)V"));
		}
		else {
			code.invokevirtual(this.cp.methodRef(this.serverSocketClass, "setSoTimeout", "(I)V"));
		}
		code.goto_(set);
		code.labelBinding(socket);
		code.aload(2);
		code.checkcast(this.socketClass);
		code.iload(3);
		code.invokevirtual(this.socketSetSoTimeout);
		code.labelBinding(set);
		MethodCode.Label tryEnd = code.newBoundLabel();
		code.aload(1);
		code.areturn();
		emitHostFailure(code, tryStart, tryEnd, 4, false, c -> c.ldc(this.cp.stringEntry("tcp-set-timeout: ")));
		return code;
	}

	/**
	 * {@code _tcpShutdown(Object handle, Object output) -> Object}:
	 * {@code rontolisp::%tcp-shutdown}, the interpreter's {@code SocketSupport.shutdown}.
	 * Ends the output half of the socket entry ({@code RontoSockets.shutdown}, after its
	 * buffer has gone out) for a non-null {@code output}, else the input half; answers
	 * null.
	 */
	private MethodCode buildTcpShutdown() {
		// Slots: 0=handle, 1=output, 2/3=the handler's exception and text
		MethodCode code = new MethodCode();
		emitCheckedEntry(code, 0, SOCKET_KIND, LispNames.TCP_SHUTDOWN_INTERNAL + " expects a connected socket handle");
		code.checkcast(this.socketClass);
		code.aload(1);
		MethodCode.Label input = code.newLabel();
		MethodCode.Label decided = code.newLabel();
		code.ifnull(input);
		code.iconst_1();
		code.goto_(decided);
		code.labelBinding(input);
		code.iconst_0();
		code.labelBinding(decided);
		code.invokestatic(this.sockBufsRef);
		MethodCode.Label tryStart = code.newBoundLabel();
		code.invokestatic(this.cp.methodRef(this.cp.classEntry(SOCKETS_CLASS), "shutdown",
				"(Ljava/net/Socket;ZLjava/util/Map;)V"));
		MethodCode.Label tryEnd = code.newBoundLabel();
		code.aconst_null();
		code.areturn();
		emitHostFailure(code, tryStart, tryEnd, 2, false, c -> c
			.ldc(this.cp.stringEntry(LispNames.TCP_SHUTDOWN_INTERNAL.toLowerCase(java.util.Locale.ROOT) + ": ")));
		return code;
	}

	/**
	 * {@code _tcpOption(Object handle, Object option, Object value) -> Object}:
	 * {@code rontolisp::%tcp-option}, the interpreter's {@code SocketSupport.option}.
	 * Gives an option of the socket entry to the host, or sends a byte of urgent data
	 * after its buffer ({@code RontoSockets.option}); answers null.
	 */
	private MethodCode buildTcpOption() {
		// Slots: 0=handle, 1=option, 2=value, 3/4=the handler's exception and text
		MethodCode code = new MethodCode();
		emitCheckedEntry(code, 0, SOCKET_KIND, LispNames.TCP_OPTION_INTERNAL + " expects a connected socket handle");
		code.checkcast(this.socketClass);
		emitUnboxInt(code, 1);
		emitUnboxInt(code, 2);
		code.invokestatic(this.sockBufsRef);
		MethodCode.Label tryStart = code.newBoundLabel();
		code.invokestatic(this.cp.methodRef(this.cp.classEntry(SOCKETS_CLASS), "option",
				"(Ljava/net/Socket;IILjava/util/Map;)V"));
		MethodCode.Label tryEnd = code.newBoundLabel();
		code.aconst_null();
		code.areturn();
		emitHostFailure(code, tryStart, tryEnd, 3, false, c -> c
			.ldc(this.cp.stringEntry(LispNames.TCP_OPTION_INTERNAL.toLowerCase(java.util.Locale.ROOT) + ": ")));
		return code;
	}

	/**
	 * {@code _tcpReadSome(Object handle, Object octets, Object start, Object end, Object
	 * wait) -> Long}: {@code rontolisp::%tcp-read-some}, the interpreter's
	 * {@code SocketSupport.readSome}. One {@code InputStream.read(byte[], int, int)} into
	 * the octet vector's bare {@code byte[]} from {@code start} below {@code end}; with a
	 * nil {@code wait} nothing when {@code available()} says nothing has come. Answers
	 * the position past the last octet stored.
	 */
	private MethodCode buildTcpReadSome() {
		// Slots: 0=handle, 1=octets, 2=start, 3=end, 4=wait, 5=in, 6=s, 7=len, 8=n,
		// 9/10=the handler's exception and text
		MethodCode code = new MethodCode();
		emitCheckedEntry(code, 0, SOCKET_KIND, LispNames.TCP_READ_SOME_INTERNAL + " expects a connected socket handle");
		code.checkcast(this.socketClass);
		MethodCode.Label tryStart = code.newBoundLabel();
		code.invokestatic(this.sockInRef);
		code.astore(5);
		emitUnboxInt(code, 2);
		code.istore(6);
		emitUnboxInt(code, 3);
		code.iload(6);
		code.isub();
		code.istore(7);
		// with no wait and nothing come, len = 0
		code.aload(4);
		MethodCode.Label sized = code.newLabel();
		code.ifnonnull(sized);
		code.aload(5);
		code.invokevirtual(this.cp.methodRef(this.cp.classEntry("java/io/InputStream"), "available", "()I"));
		code.ifgt(sized);
		code.iconst_0();
		code.istore(7);
		code.labelBinding(sized);
		code.iconst_0();
		code.istore(8);
		code.iload(7);
		MethodCode.Label counted = code.newLabel();
		code.ifle(counted);
		// n = in.read((byte[]) octets, s, len), 0 at the end
		code.aload(5);
		code.aload(1);
		code.checkcast(this.cp.classEntry("[B"));
		code.iload(6);
		code.iload(7);
		code.invokevirtual(this.cp.methodRef(this.cp.classEntry("java/io/InputStream"), "read", "([BII)I"));
		code.istore(8);
		code.iload(8);
		code.ifge(counted);
		code.iconst_0();
		code.istore(8);
		code.labelBinding(counted);
		code.iload(6);
		code.iload(8);
		code.iadd();
		emitBoxLong(code);
		MethodCode.Label tryEnd = code.newBoundLabel();
		code.areturn();
		emitHostFailure(code, tryStart, tryEnd, 9, false, c -> c.ldc(this.cp.stringEntry("read-sequence: ")));
		return code;
	}

	/**
	 * {@code _sockReadSeq(Object socket, Object octets, Object start, Object end) -> Long}:
	 * the socket arm of {@code _readSeqPacked} -- {@code read-sequence} of an octet
	 * vector, its bare {@code byte[]} filled by one {@code readNBytes} from {@code start}
	 * (0 for null) below {@code end} (the length for null), as much as comes before the
	 * end of the stream. Answers the fill position.
	 */
	private MethodCode buildSockReadSeq() {
		// Slots: 0=socket, 1=octets, 2=start, 3=end, 4=s, 5=e, 6/7=the handler's
		// exception and text
		MethodCode code = new MethodCode();
		ClassEntry bytesClass = this.cp.classEntry("[B");
		code.iconst_0();
		code.istore(4);
		code.aload(2);
		MethodCode.Label started = code.newLabel();
		code.ifnull(started);
		emitUnboxInt(code, 2);
		code.istore(4);
		code.labelBinding(started);
		code.aload(1);
		code.checkcast(bytesClass);
		code.arraylength();
		code.istore(5);
		code.aload(3);
		MethodCode.Label ended = code.newLabel();
		code.ifnull(ended);
		emitUnboxInt(code, 3);
		code.istore(5);
		code.labelBinding(ended);
		MethodCode.Label tryStart = code.newBoundLabel();
		code.aload(0);
		code.checkcast(this.socketClass);
		code.invokestatic(this.sockInRef);
		code.aload(1);
		code.checkcast(bytesClass);
		code.iload(4);
		code.iload(5);
		code.iload(4);
		code.isub();
		code.invokevirtual(this.cp.methodRef(this.cp.classEntry("java/io/InputStream"), "readNBytes", "([BII)I"));
		code.iload(4);
		code.iadd();
		emitBoxLong(code);
		MethodCode.Label tryEnd = code.newBoundLabel();
		code.areturn();
		emitHostFailure(code, tryStart, tryEnd, 6, false, c -> c.ldc(this.cp.stringEntry("read-sequence: ")));
		return code;
	}

	/**
	 * {@code _tcpSocket(Object host, Object port) -> Long handle}:
	 * {@code rontolisp::%tcp-socket}, the interpreter's {@code SocketSupport.open}. A
	 * socket not connected yet ({@code RontoSockets.open}, whose empty host is every
	 * interface), bound to {@code host:port} when the port is not nil -- every interface
	 * for a nil host -- and stored in the stream table.
	 */
	private MethodCode buildTcpSocket() {
		// Slots: 0=host, 1=port, 2=h (String or null), 3=p (int), 4/5=the handler's
		// exception and text
		MethodCode code = new MethodCode();
		code.iconst_m1();
		code.istore(3);
		code.aconst_null();
		code.astore(2);
		code.aload(1);
		MethodCode.Label checked = code.newLabel();
		code.ifnull(checked);
		emitCheckedPort(code, 1, LispNames.TCP_SOCKET_INTERNAL);
		code.istore(3);
		code.aload(0);
		code.ifnull(checked);
		emitCheckedString(code, 0, 2, LispNames.TCP_SOCKET_INTERNAL);
		code.labelBinding(checked);
		MethodCode.Label tryStart = code.newBoundLabel();
		// RontoSockets.open(h == null ? "" : h, p): an empty host is every interface
		code.aload(2);
		MethodCode.Label named = code.newLabel();
		MethodCode.Label hosted = code.newLabel();
		code.ifnonnull(named);
		code.ldc(this.cp.stringEntry(""));
		code.goto_(hosted);
		code.labelBinding(named);
		code.aload(2);
		code.labelBinding(hosted);
		code.iload(3);
		code.invokestatic(
				this.cp.methodRef(this.cp.classEntry(SOCKETS_CLASS), "open", "(Ljava/lang/String;I)Ljava/net/Socket;"));
		code.invokestatic(this.addStreamRef);
		code.areturn();
		emitListenFailure(code, tryStart,
				LispNames.TCP_SOCKET_INTERNAL.toLowerCase(java.util.Locale.ROOT) + ": cannot bind to ", 2, 3, 4, false);
		return code;
	}

	/**
	 * {@code _tcpConnectSocket(Object handle, Object host, Object port, Object millis) ->
	 * Object}: {@code rontolisp::%tcp-connect-socket}, the interpreter's
	 * {@code SocketSupport.connect}. Connects the socket {@code _tcpSocket} made within
	 * the milliseconds ({@code _sockMs}, nil for no limit) after sending what every
	 * socket's buffer holds, and answers the handle.
	 */
	private MethodCode buildTcpConnectSocket() {
		// Slots: 0=handle, 1=host, 2=port, 3=millis, 4=socket, 5=h (String), 6=p (int),
		// 7=ms (int), 8/9=the handler's exception and text
		MethodCode code = new MethodCode();
		emitCheckedEntry(code, 0, SOCKET_KIND, LispNames.TCP_CONNECT_SOCKET_INTERNAL + " expects a socket handle");
		code.checkcast(this.socketClass);
		code.astore(4);
		emitCheckedString(code, 1, 5, LispNames.TCP_CONNECT_SOCKET_INTERNAL);
		emitCheckedPort(code, 2, LispNames.TCP_CONNECT_SOCKET_INTERNAL);
		code.istore(6);
		code.aload(3);
		code.invokestatic(this.cp.methodRef(this.thisClassRef, SOCK_MS_METHOD, SOCK_MS_DESC));
		code.istore(7);
		code.invokestatic(this.sockFlushAllRef);
		MethodCode.Label tryStart = code.newBoundLabel();
		code.aload(4);
		code.aload(5);
		code.iload(6);
		code.iload(7);
		code.invokestatic(this.cp.methodRef(this.cp.classEntry(SOCKETS_CLASS), "connect",
				"(Ljava/net/Socket;Ljava/lang/String;II)V"));
		MethodCode.Label tryEnd = code.newBoundLabel();
		code.aload(0);
		code.areturn();
		emitHostFailure(code, tryStart, tryEnd, 8, false, c -> {
			c.ldc(this.cp.stringEntry("tcp-connect: cannot connect to "));
			emitHostPort(c, 5, 6, false);
		});
		return code;
	}

	/** Pushes {@code (int) ((Long) slot<slot>).longValue()}. */
	private void emitUnboxInt(MethodCode code, int slot) {
		code.aload(slot);
		code.checkcast(this.longClass);
		code.invokevirtual(this.longValue);
		code.l2i();
	}

	/**
	 * {@code _tcpLocalAddress(Object handle) -> String}. Returns the local/bound IP
	 * address of a listener or socket entry, quote-framed like every runtime string.
	 */
	private MethodCode buildTcpLocalAddress() {
		// Slots: 0=handle, 1=entry
		MethodCode code = new MethodCode();
		emitCheckedEntry(code, 0, SOCKET_KIND | LISTENER_KIND,
				LispNames.TCP_LOCAL_ADDRESS + " expects a socket or listener handle");
		code.astore(1);
		code.aload(1);
		code.instanceOf(this.serverSocketClass);
		MethodCode.Label ifSock = code.newLabel();
		code.ifeq(ifSock);
		// "\"".concat(((ServerSocket) entry).getInetAddress().getHostAddress()) + "\""
		code.ldc(this.quoteStr);
		code.aload(1);
		code.checkcast(this.serverSocketClass);
		code.invokevirtual(this.serverSocketGetInetAddress);
		emitHostAddressReturn(code);
		code.labelBinding(ifSock);
		code.ldc(this.quoteStr);
		code.aload(1);
		code.checkcast(this.socketClass);
		code.invokevirtual(this.socketGetLocalAddress);
		emitHostAddressReturn(code);
		return code;
	}

	/**
	 * {@code _tcpPeerAddress(Object handle) -> String}. Returns the remote IP address of
	 * a connected socket entry, quote-framed like every runtime string.
	 */
	private MethodCode buildTcpPeerAddress() {
		// Slots: 0=handle, 1=entry
		MethodCode code = new MethodCode();
		emitCheckedEntry(code, 0, SOCKET_KIND, LispNames.TCP_PEER_ADDRESS + " expects a connected socket handle");
		code.astore(1);
		code.ldc(this.quoteStr);
		code.aload(1);
		code.checkcast(this.socketClass);
		code.invokevirtual(this.socketGetInetAddress);
		emitHostAddressReturn(code);
		return code;
	}

	/**
	 * {@code _tcpPeerPort(Object handle) -> Long}. Returns the remote port of a connected
	 * socket entry.
	 */
	private MethodCode buildTcpPeerPort() {
		MethodCode code = new MethodCode();
		emitCheckedEntry(code, 0, SOCKET_KIND, LispNames.TCP_PEER_PORT + " expects a connected socket handle");
		code.checkcast(this.socketClass);
		code.invokevirtual(this.socketGetPort);
		emitBoxLong(code);
		code.areturn();
		return code;
	}

	/**
	 * Emits the shared tail of the address accessors: with the opening quote string and
	 * an {@code InetAddress} on the stack, appends
	 * {@code .getHostAddress()}-concat-closing-quote and returns.
	 */
	private void emitHostAddressReturn(MethodCode code) {
		code.invokevirtual(this.inetGetHostAddress);
		code.invokevirtual(this.stringConcat);
		code.ldc(this.quoteStr);
		code.invokevirtual(this.stringConcat);
		code.areturn();
	}

	/**
	 * {@code synchronized _sockBufs() -> Map}: the socket-to-buffer map in
	 * {@code _sockBufs}, a {@code ConcurrentHashMap} made on the first call. A
	 * {@code Socket} keeps {@code Object}'s identity equality, so a socket is its own
	 * key.
	 */
	private MethodCode buildSockBufs() {
		MethodCode code = new MethodCode();
		ClassEntry mapClass = this.cp.classEntry("java/util/concurrent/ConcurrentHashMap");
		// if (_sockBufs == null) _sockBufs = new ConcurrentHashMap(); return _sockBufs;
		code.getstatic(this.sockBufsField);
		MethodCode.Label made = code.newLabel();
		code.ifnonnull(made);
		code.new_(mapClass);
		code.dup();
		code.invokespecial(this.cp.methodRef(mapClass, "<init>", "()V"));
		code.putstatic(this.sockBufsField);
		code.labelBinding(made);
		code.getstatic(this.sockBufsField);
		code.areturn();
		return code;
	}

	/**
	 * {@code _sockOut(Socket s) -> OutputStream}: the socket's output buffer, a
	 * {@code BufferedOutputStream} of {@link #SOCK_BUFFER_SIZE} bytes made on its first
	 * write. Every socket write goes through it.
	 */
	private MethodCode buildSockOut() {
		// Slots: 0=s, 1=map, 2=buffer, 3=prev
		MethodCode code = new MethodCode();
		ClassEntry mapClass = this.cp.classEntry("java/util/Map");
		ClassEntry bufferedClass = this.cp.classEntry("java/io/BufferedOutputStream");
		ClassEntry outputStreamClass = this.cp.classEntry("java/io/OutputStream");
		// map = _sockBufs(); buffer = map.get(s); if (buffer != null) return buffer;
		code.invokestatic(this.sockBufsRef);
		code.astore(1);
		code.aload(1);
		code.aload(0);
		code.invokeinterface(this.cp.interfaceMethodRef(mapClass, "get", "(Ljava/lang/Object;)Ljava/lang/Object;"));
		code.astore(2);
		code.aload(2);
		MethodCode.Label done = code.newLabel();
		code.ifnonnull(done);
		// buffer = new BufferedOutputStream(s.getOutputStream(), SIZE);
		code.new_(bufferedClass);
		code.dup();
		code.aload(0);
		code.invokevirtual(this.socketGetOutputStream);
		code.loadConstant(SOCK_BUFFER_SIZE);
		code.invokespecial(this.cp.methodRef(bufferedClass, "<init>", "(Ljava/io/OutputStream;I)V"));
		code.astore(2);
		// prev = map.putIfAbsent(s, buffer); if (prev != null) buffer = prev;
		code.aload(1);
		code.aload(0);
		code.aload(2);
		code.invokeinterface(this.cp.interfaceMethodRef(mapClass, "putIfAbsent",
				"(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"));
		code.astore(3);
		code.aload(3);
		code.ifnull(done);
		code.aload(3);
		code.astore(2);
		code.labelBinding(done);
		code.aload(2);
		code.checkcast(outputStreamClass);
		code.areturn();
		return code;
	}

	/**
	 * {@code _sockIn(Socket s) -> InputStream}: the socket's input, a
	 * {@code RontoSocketInput} made on its first read over the socket's input stream and
	 * the output buffers in {@code _sockBufs}, which it sends before every host read -- a
	 * single-threaded program writes on one socket and then waits on its peer's end,
	 * which may be another socket of the same program.
	 */
	private MethodCode buildSockIn() {
		MethodCode code = new MethodCode();
		ClassEntry inputClass = this.cp.classEntry(SOCKET_INPUT_CLASS);
		String inputDesc = "L" + SOCKET_INPUT_CLASS + ";";
		// return RontoSocketInput.of(s, _sockBufs != null ? _sockBufs : _sockBufs()) --
		// the field read first, so a read does not take _sockBufs()'s lock
		code.aload(0);
		code.getstatic(this.sockBufsField);
		code.dup();
		MethodCode.Label made = code.newLabel();
		code.ifnonnull(made);
		code.pop();
		code.invokestatic(this.sockBufsRef);
		code.labelBinding(made);
		code.invokestatic(this.cp.methodRef(inputClass, "of", "(Ljava/net/Socket;Ljava/util/Map;)" + inputDesc));
		code.areturn();
		return code;
	}

	/**
	 * {@code _sockFlushAll()}: sends what every socket's buffer holds. A flush that fails
	 * is skipped: its bytes stay buffered, and the socket's own next write or flush
	 * reports the failure.
	 */
	private MethodCode buildSockFlushAll() {
		// Slots: 0=iterator, 1=buffer
		MethodCode code = new MethodCode();
		ClassEntry iteratorClass = this.cp.classEntry("java/util/Iterator");
		// Iterator it = _sockBufs().values().iterator();
		code.invokestatic(this.sockBufsRef);
		code.invokeinterface(
				this.cp.interfaceMethodRef(this.cp.classEntry("java/util/Map"), "values", "()Ljava/util/Collection;"));
		code.invokeinterface(this.cp.interfaceMethodRef(this.cp.classEntry("java/util/Collection"), "iterator",
				"()Ljava/util/Iterator;"));
		code.astore(0);
		// while (it.hasNext()) try { ((OutputStream) it.next()).flush(); } catch
		// (IOException e) { }
		MethodCode.Label loop = code.newBoundLabel();
		code.aload(0);
		code.invokeinterface(this.cp.interfaceMethodRef(iteratorClass, "hasNext", "()Z"));
		MethodCode.Label done = code.newLabel();
		code.ifeq(done);
		code.aload(0);
		code.invokeinterface(this.cp.interfaceMethodRef(iteratorClass, "next", "()Ljava/lang/Object;"));
		code.astore(1);
		MethodCode.Label tryStart = code.newBoundLabel();
		emitFlushBuffer(code, 1);
		MethodCode.Label tryEnd = code.newBoundLabel();
		code.goto_(loop);
		MethodCode.Label failed = code.newBoundLabel();
		code.pop();
		code.goto_(loop);
		code.labelBinding(done);
		code.return_();
		code.exceptionCatch(tryStart, tryEnd, failed, this.cp.classEntry("java/io/IOException"));
		return code;
	}

	/**
	 * {@code _sockDetach(Socket s)}: drops the socket's buffer after sending what it
	 * holds -- before {@code close}, and before a TLS upgrade, whose socket writes
	 * through a buffer of its own. A failed send propagates.
	 */
	private MethodCode buildSockDetach() {
		// Slots: 0=s, 1=buffer
		MethodCode code = new MethodCode();
		// RontoSocketInput.drop(s);
		code.aload(0);
		code.invokestatic(this.cp.methodRef(this.cp.classEntry(SOCKET_INPUT_CLASS), "drop", "(Ljava/net/Socket;)V"));
		// buffer = _sockBufs().remove(s); if (buffer != null) buffer.flush();
		code.invokestatic(this.sockBufsRef);
		code.aload(0);
		code.invokeinterface(this.cp.interfaceMethodRef(this.cp.classEntry("java/util/Map"), "remove",
				"(Ljava/lang/Object;)Ljava/lang/Object;"));
		code.astore(1);
		code.aload(1);
		MethodCode.Label done = code.newLabel();
		code.ifnull(done);
		emitFlushBuffer(code, 1);
		code.labelBinding(done);
		code.return_();
		return code;
	}

	/**
	 * {@code _sockClose(Socket s)}: {@code close} on a connected socket --
	 * {@code _sockDetach(s)}, whose failure (the peer reset the connection) does not stop
	 * the close, then {@code s.close()}.
	 */
	private MethodCode buildSockClose() {
		MethodCode code = new MethodCode();
		MethodCode.Label tryStart = code.newBoundLabel();
		code.aload(0);
		code.invokestatic(this.sockDetachRef);
		MethodCode.Label tryEnd = code.newBoundLabel();
		MethodCode.Label close = code.newLabel();
		code.goto_(close);
		MethodCode.Label failed = code.newBoundLabel();
		code.pop();
		code.labelBinding(close);
		code.aload(0);
		code.invokevirtual(this.socketClose);
		code.return_();
		code.exceptionCatch(tryStart, tryEnd, failed, this.cp.classEntry("java/io/IOException"));
		return code;
	}

	/** {@code ((OutputStream) <slot>).flush();} */
	private void emitFlushBuffer(MethodCode code, int slot) {
		ClassEntry outputStreamClass = this.cp.classEntry("java/io/OutputStream");
		code.aload(slot);
		code.checkcast(outputStreamClass);
		code.invokevirtual(this.cp.methodRef(outputStreamClass, "flush", "()V"));
	}

	/**
	 * {@code _sockReadLine(Object socket) -> Object}. Reads bytes up to a {@code \n}
	 * (exclusive, one trailing {@code \r} stripped), decodes UTF-8 and wraps the line
	 * with the internal {@code '"'} prefix/suffix; returns {@code null} (nil) when the
	 * peer closed before any byte arrived. With {@code pair} it is
	 * {@code _sockReadLinePair}, answering the cons {@code (line . missing-newline-p)} --
	 * {@code "T"} when the peer's close ended the line -- for
	 * {@code JvmIoRuntimeBuilder}'s {@code _readLinePair}.
	 */
	private MethodCode buildSockReadLine(boolean pair) {
		// Slots: 0=socket, 1=in (InputStream), 2=baos, 3=b (int), 4=bytes, 5=len (int)
		MethodCode code = new MethodCode();
		MethodCode.Label tryStart = code.newBoundLabel();
		// in = ((Socket) socket).getInputStream();
		code.aload(0);
		code.checkcast(this.socketClass);
		code.invokestatic(this.sockInRef);
		code.astore(1);
		// baos = new ByteArrayOutputStream();
		code.new_(this.baosClass);
		code.dup();
		code.invokespecial(this.baosInit);
		code.astore(2);
		// b = in.read(); if (b < 0) return null;
		code.aload(1);
		code.invokevirtual(this.inputStreamRead);
		code.istore(3);
		code.iload(3);
		MethodCode.Label ifData = code.newLabel();
		code.ifge(ifData);
		code.aconst_null();
		code.areturn();
		code.labelBinding(ifData);
		// while (b >= 0 && b != '\n') { baos.write(b); b = in.read(); }
		MethodCode.Label loopStart = code.newBoundLabel();
		code.iload(3);
		MethodCode.Label ifEof = code.newLabel();
		code.iflt(ifEof);
		code.iload(3);
		code.loadConstant('\n');
		MethodCode.Label ifNl = code.newLabel();
		code.if_icmpeq(ifNl);
		code.aload(2);
		code.iload(3);
		code.invokevirtual(this.baosWrite);
		code.aload(1);
		code.invokevirtual(this.inputStreamRead);
		code.istore(3);
		code.goto_(loopStart);
		code.labelBinding(ifEof);
		code.labelBinding(ifNl);
		// bytes = baos.toByteArray(); len = bytes.length;
		code.aload(2);
		code.invokevirtual(this.baosToByteArray);
		code.astore(4);
		code.aload(4);
		code.arraylength();
		code.istore(5);
		// if (len > 0 && bytes[len - 1] == '\r') len--;
		code.iload(5);
		MethodCode.Label ifEmpty = code.newLabel();
		code.ifle(ifEmpty);
		code.aload(4);
		code.iload(5);
		code.iconst_1();
		code.isub();
		code.baload();
		code.loadConstant('\r');
		MethodCode.Label ifNoCr = code.newLabel();
		code.if_icmpne(ifNoCr);
		code.iload(5);
		code.iconst_1();
		code.isub();
		code.istore(5);
		code.labelBinding(ifEmpty);
		code.labelBinding(ifNoCr);
		if (pair) {
			// return new Object[] {line, b < 0 ? "T" : null};
			code.iconst_2();
			code.anewarray(this.cp.classEntry("java/lang/Object"));
			code.dup();
			code.iconst_0();
		}
		// return "\"".concat(new String(bytes, 0, len, UTF_8)).concat("\"");
		code.ldc(this.quoteStr);
		code.new_(this.stringClassRef);
		code.dup();
		code.aload(4);
		code.iconst_0();
		code.iload(5);
		code.getstatic(this.utf8Field);
		code.invokespecial(this.stringInitBytes);
		code.invokevirtual(this.stringConcat);
		code.ldc(this.quoteStr);
		code.invokevirtual(this.stringConcat);
		if (pair) {
			code.aastore();
			code.dup();
			code.iconst_1();
			code.iload(3);
			MethodCode.Label closed = code.newLabel();
			code.iflt(closed);
			code.aconst_null();
			MethodCode.Label stored = code.newLabel();
			code.goto_(stored);
			code.labelBinding(closed);
			code.ldc(this.cp.stringEntry("T"));
			code.labelBinding(stored);
			code.aastore();
		}
		code.areturn();
		emitStreamFailure(code, tryStart, 6, "read-line: ");
		return code;
	}

	/**
	 * {@code _sockWriteLine(Object str, Object socket) -> str}. Writes the string content
	 * (without the surrounding quotes) plus a newline to the socket's output buffer,
	 * UTF-8.
	 */
	private MethodCode buildSockWriteLine() {
		// Slots: 0=str, 1=socket, 2=content (String)
		MethodCode code = new MethodCode();
		emitStripQuotes(code, 0, 2);
		MethodCode.Label tryStart = code.newBoundLabel();
		// content = content.concat("\n");
		code.aload(2);
		code.ldc(this.newlineStr);
		code.invokevirtual(this.stringConcat);
		code.astore(2);
		// ((Socket) socket).getOutputStream().write(content.getBytes(UTF_8));
		code.aload(1);
		code.checkcast(this.socketClass);
		code.invokestatic(this.sockOutRef);
		code.aload(2);
		code.getstatic(this.utf8Field);
		code.invokevirtual(this.stringGetBytes);
		code.invokevirtual(this.outputStreamWriteBytes);
		code.aload(0);
		code.areturn();
		emitStreamFailure(code, tryStart, 3, "write-line: ");
		return code;
	}

	/**
	 * {@code _sockWriteString(Object str, Object socket) -> str}.
	 * {@link #buildSockWriteLine} without the newline: the string content (quotes
	 * stripped) UTF-8-encoded onto the socket's output buffer. Reached from
	 * {@code _writeString} -- and therefore from {@code write-char}, which lowers to
	 * {@code write-string} on every backend.
	 */
	private MethodCode buildSockWriteString() {
		// Slots: 0=str, 1=socket, 2=content (String)
		MethodCode code = new MethodCode();
		emitStripQuotes(code, 0, 2);
		MethodCode.Label tryStart = code.newBoundLabel();
		// ((Socket) socket).getOutputStream().write(content.getBytes(UTF_8));
		code.aload(1);
		code.checkcast(this.socketClass);
		code.invokestatic(this.sockOutRef);
		code.aload(2);
		code.getstatic(this.utf8Field);
		code.invokevirtual(this.stringGetBytes);
		code.invokevirtual(this.outputStreamWriteBytes);
		code.aload(0);
		code.areturn();
		emitStreamFailure(code, tryStart, 3, "write-string: ");
		return code;
	}

	/**
	 * {@code _sockReadByte(Object socket) -> int}. One byte off the socket's input
	 * stream, -1 at the peer's close; the {@code read-byte} arm of {@code _readByte}.
	 */
	private MethodCode buildSockReadByte() {
		// Slots: 0=socket
		MethodCode code = new MethodCode();
		MethodCode.Label tryStart = code.newBoundLabel();
		code.aload(0);
		code.checkcast(this.socketClass);
		code.invokestatic(this.sockInRef);
		code.invokevirtual(this.inputStreamRead);
		code.ireturn();
		emitStreamFailure(code, tryStart, 1, "read-byte: ");
		return code;
	}

	/**
	 * {@code _sockWriteByte(Object socket, int b)}. One byte onto the socket's output
	 * buffer; the {@code write-byte} arm of {@code _writeByte}.
	 */
	private MethodCode buildSockWriteByte() {
		// Slots: 0=socket, 1=b
		MethodCode code = new MethodCode();
		MethodCode.Label tryStart = code.newBoundLabel();
		code.aload(0);
		code.checkcast(this.socketClass);
		code.invokestatic(this.sockOutRef);
		code.iload(1);
		code.invokevirtual(this.cp.methodRef(this.cp.classEntry("java/io/OutputStream"), "write", "(I)V"));
		code.return_();
		emitStreamFailure(code, tryStart, 2, "write-byte: ");
		return code;
	}

	/**
	 * {@code _sockReadChar(Object socket) -> Object}. One character -- a Unicode CODE
	 * POINT boxed as {@code int[1]}, the runtime CHARACTER representation -- decoded
	 * octet by octet off the socket's input by the travelling
	 * {@code RontoSocketInput.readCodePoint}, the interpreter's decoder; {@code null}
	 * (nil) when the peer closed before any byte arrived, which {@code _readChar} turns
	 * into its eof contract. Never a {@code Reader}: one wrapped around the socket would
	 * read ahead and swallow bytes a following {@code read-byte}/{@code read-line} owes
	 * the caller. With {@code peek}, {@code _sockPeekChar}: the same character by
	 * {@code peekCodePoint}, its octets left for the next read.
	 */
	private MethodCode buildSockReadChar(boolean peek) {
		// Slots: 0=socket, 1=code point (int)
		MethodCode code = new MethodCode();
		MethodCode.Label tryStart = code.newBoundLabel();
		// int cp = ((RontoSocketInput) _sockIn((Socket) socket)).readCodePoint();
		code.aload(0);
		code.checkcast(this.socketClass);
		code.invokestatic(this.sockInRef);
		ClassEntry inputClass = this.cp.classEntry(SOCKET_INPUT_CLASS);
		code.checkcast(inputClass);
		code.invokevirtual(this.cp.methodRef(inputClass, peek ? "peekCodePoint" : "readCodePoint", "()I"));
		code.istore(1);
		// if (cp < 0) return null; return int[1]{cp};
		code.iload(1);
		MethodCode.Label ifData = code.newLabel();
		code.ifge(ifData);
		code.aconst_null();
		code.areturn();
		code.labelBinding(ifData);
		emitBoxCodePoint(code, 1);
		emitStreamFailure(code, tryStart, 2, peek ? "peek-char: " : "read-char: ");
		return code;
	}

	/** Emits {@code return int[1]{slot}} -- the runtime CHARACTER representation. */
	private static void emitBoxCodePoint(MethodCode code, int slot) {
		code.iconst_1();
		code.newarray(TypeKind.INT);
		code.dup();
		code.iconst_0();
		code.iload(slot);
		code.iastore();
		code.areturn();
	}

	/** Emits {@code slot<target> = ((String) slot<src>).substring(1, length() - 1)}. */
	private void emitStripQuotes(MethodCode code, int srcSlot, int targetSlot) {
		code.aload(srcSlot);
		// A mutable character vector renders to its quote-framed string first; any
		// other value passes through (null without the array runtime -- no character
		// vector can exist then).
		if (this.strvRef != null) {
			code.invokestatic(this.strvRef);
		}
		code.checkcast(this.stringClass);
		code.astore(targetSlot);
		code.aload(targetSlot);
		code.iconst_1();
		code.aload(targetSlot);
		code.invokevirtual(this.stringLength);
		code.iconst_1();
		code.isub();
		code.invokevirtual(this.stringSubstring);
		code.astore(targetSlot);
	}

	/**
	 * Emits {@code _sockEntry(slot<handleSlot>, kinds, refusal)}: the open entry of one
	 * of {@code kinds} the handle names, or the operator's refusal.
	 */
	private void emitCheckedEntry(MethodCode code, int handleSlot, int kinds, String refusal) {
		code.aload(handleSlot);
		code.loadConstant(kinds);
		code.ldc(this.cp.stringEntry(refusal));
		code.invokestatic(this.cp.methodRef(this.thisClassRef, SOCK_ENTRY_METHOD, SOCK_ENTRY_DESC));
	}

	/**
	 * Emits {@code slot<target> = _sockStr(slot<src>, "OP")}: the string's characters, or
	 * the operator's {@code STRING} type-error.
	 */
	private void emitCheckedString(MethodCode code, int srcSlot, int targetSlot, String operator) {
		code.aload(srcSlot);
		code.ldc(this.cp.stringEntry(operator));
		code.invokestatic(this.cp.methodRef(this.thisClassRef, SOCK_STR_METHOD, SOCK_STR_DESC));
		code.astore(targetSlot);
	}

	/**
	 * Pushes {@code _sockPort(slot<src>, "OP")}: the port as an {@code int}, or the
	 * operator's {@code (INTEGER 0 65535)} type-error.
	 */
	private void emitCheckedPort(MethodCode code, int srcSlot, String operator) {
		code.aload(srcSlot);
		code.ldc(this.cp.stringEntry(operator));
		code.invokestatic(this.cp.methodRef(this.thisClassRef, SOCK_PORT_METHOD, SOCK_PORT_DESC));
	}

	/**
	 * Emits the checked arguments of {@link #buildTlsListen} / {@link #buildTlsListenP12}
	 * in the interpreter's order: slot 4 = the keystore (a path or Base64), slot 5 = the
	 * password as a {@code char[]}, slot 11 = the port, slot 12 = the host or null.
	 */
	private void emitListenArgs(MethodCode code, String operator) {
		emitCheckedString(code, 0, 4, operator);
		emitCheckedString(code, 1, 5, operator);
		emitCheckedPort(code, 2, operator);
		code.istore(11);
		code.aconst_null();
		code.astore(12);
		code.aload(3);
		MethodCode.Label noHost = code.newLabel();
		code.ifnull(noHost);
		emitCheckedString(code, 3, 12, operator);
		code.labelBinding(noHost);
	}

	/**
	 * {@code _sockEntry(Object h, int kinds, String refusal) -> Object}: the
	 * {@code _streams} entry a {@code Long} handle names when it is a {@code Socket}
	 * (kinds bit 1) or a {@code ServerSocket} (bit 2); anything else -- a value that is
	 * no handle, a handle past the table or with no table at all, a closed or other
	 * stream's entry -- throws {@code new RuntimeException(refusal)}, the interpreter's
	 * simple-error.
	 */
	private MethodCode buildSockEntry() {
		// Slots: 0=h, 1=kinds, 2=refusal, 3=entry, 4=table, 5-6=i (long)
		MethodCode code = new MethodCode();
		MethodCode.Label refuse = code.newLabel();
		code.aload(0);
		code.instanceOf(this.longClass);
		code.ifeq(refuse);
		code.getstatic(this.streamsField);
		code.astore(4);
		code.aload(4);
		code.ifnull(refuse);
		code.aload(0);
		code.checkcast(this.longClass);
		code.invokevirtual(this.longValue);
		code.lstore(5);
		code.lload(5);
		code.lconst_0();
		code.lcmp();
		code.iflt(refuse);
		code.lload(5);
		code.aload(4);
		code.arraylength();
		code.i2l();
		code.lcmp();
		code.ifge(refuse);
		code.aload(4);
		code.lload(5);
		code.l2i();
		code.aaload();
		code.astore(3);
		MethodCode.Label notSocket = code.newLabel();
		code.iload(1);
		code.loadConstant(SOCKET_KIND);
		code.iand();
		code.ifeq(notSocket);
		code.aload(3);
		code.instanceOf(this.socketClass);
		code.ifeq(notSocket);
		code.aload(3);
		code.areturn();
		code.labelBinding(notSocket);
		code.iload(1);
		code.loadConstant(LISTENER_KIND);
		code.iand();
		code.ifeq(refuse);
		code.aload(3);
		code.instanceOf(this.serverSocketClass);
		code.ifeq(refuse);
		code.aload(3);
		code.areturn();
		code.labelBinding(refuse);
		ClassEntry rte = this.cp.classEntry("java/lang/RuntimeException");
		code.new_(rte);
		code.dup();
		code.aload(2);
		code.invokespecial(this.cp.methodRef(rte, "<init>", "(Ljava/lang/String;)V"));
		code.athrow();
		return code;
	}

	/**
	 * {@code _sockStr(Object x, String op) -> String}: a string's characters (a mutable
	 * character vector rendered first), or {@code throw _opTypeErr(_teOf(x, STRING), op,
	 * FUNNEL_TYPE)} -- a symbol is a bare {@code String}, so the quote frame decides.
	 */
	private MethodCode buildSockStr() {
		// Slots: 0=x, 1=op, 2=s
		MethodCode code = new MethodCode();
		MethodCode.Label refuse = code.newLabel();
		code.aload(0);
		if (this.strvRef != null) {
			code.invokestatic(this.strvRef);
		}
		code.astore(2);
		code.aload(2);
		code.instanceOf(this.stringClass);
		code.ifeq(refuse);
		code.aload(2);
		code.checkcast(this.stringClass);
		code.ldc(this.quoteStr);
		code.invokevirtual(this.cp.methodRef(this.stringClass, "startsWith", "(Ljava/lang/String;)Z"));
		code.ifeq(refuse);
		code.aload(2);
		code.checkcast(this.stringClass);
		code.iconst_1();
		code.aload(2);
		code.checkcast(this.stringClass);
		code.invokevirtual(this.stringLength);
		code.iconst_1();
		code.isub();
		code.invokevirtual(this.stringSubstring);
		code.areturn();
		code.labelBinding(refuse);
		emitThrowOperandTypeError(code, OperandTypes.Kind.STRING.name());
		return code;
	}

	/**
	 * {@code _sockPort(Object x, String op) -> int}: an integer in
	 * {@code (INTEGER 0 65535)}, or that type's type-error under {@code op}.
	 */
	private MethodCode buildSockPort() {
		// Slots: 0=x, 1=op, 2-3=v (long)
		MethodCode code = new MethodCode();
		MethodCode.Label refuse = code.newLabel();
		code.aload(0);
		code.instanceOf(this.longClass);
		code.ifeq(refuse);
		code.aload(0);
		code.checkcast(this.longClass);
		code.invokevirtual(this.longValue);
		code.lstore(2);
		code.lload(2);
		code.lconst_0();
		code.lcmp();
		code.iflt(refuse);
		code.lload(2);
		code.ldc(this.cp.entries().longEntry(65535L));
		code.lcmp();
		code.ifgt(refuse);
		code.lload(2);
		code.l2i();
		code.ireturn();
		code.labelBinding(refuse);
		emitThrowOperandTypeError(code, OperandTypes.PORT_TYPE);
		return code;
	}

	/**
	 * {@code _sockMs(Object x) -> int}: {@code tcp-set-timeout}'s milliseconds -- nil is
	 * 0 (no deadline), a count past an {@code int}'s range the longest one -- or the
	 * {@code (OR NULL (INTEGER 0))} type-error under {@code TCP-SET-TIMEOUT}.
	 */
	private MethodCode buildSockMs() {
		// Slots: 0=x, 1=op, 2-3=v (long)
		MethodCode code = new MethodCode();
		MethodCode.Label refuse = code.newLabel();
		MethodCode.Label notLong = code.newLabel();
		MethodCode.Label notNil = code.newLabel();
		code.aload(0);
		code.ifnonnull(notNil);
		code.iconst_0();
		code.ireturn();
		code.labelBinding(notNil);
		code.ldc(this.cp.stringEntry(LispNames.TCP_SET_TIMEOUT));
		code.astore(1);
		code.aload(0);
		code.instanceOf(this.longClass);
		code.ifeq(notLong);
		code.aload(0);
		code.checkcast(this.longClass);
		code.invokevirtual(this.longValue);
		code.lstore(2);
		code.lload(2);
		code.lconst_0();
		code.lcmp();
		code.iflt(refuse);
		code.lload(2);
		code.ldc(this.cp.entries().longEntry(Integer.MAX_VALUE));
		code.invokestatic(this.cp.methodRef(this.cp.classEntry("java/lang/Math"), "min", "(JJ)J"));
		code.l2i();
		code.ireturn();
		code.labelBinding(notLong);
		ClassEntry bigClass = this.cp.classEntry("java/math/BigInteger");
		code.aload(0);
		code.instanceOf(bigClass);
		code.ifeq(refuse);
		code.aload(0);
		code.checkcast(bigClass);
		code.invokevirtual(this.cp.methodRef(bigClass, "signum", "()I"));
		code.ifle(refuse);
		code.ldc(this.cp.entries().intEntry(Integer.MAX_VALUE));
		code.ireturn();
		code.labelBinding(refuse);
		emitThrowOperandTypeError(code, OperandTypes.TIMEOUT_TYPE);
		return code;
	}

	/**
	 * Emits {@code throw _opTypeErr(_teOf(x, type), op, FUNNEL_TYPE)} for a check helper
	 * whose operand is local 0 and whose operator name is local 1: the report
	 * {@code OP: The value X is not of type T}, and under a landing pad the datum and the
	 * type, as the interpreter's {@code OperandTypeException} carries them.
	 */
	private void emitThrowOperandTypeError(MethodCode code, Object type) {
		code.aload(0);
		JvmArrayRuntimeBuilder.emitTypeValue(code, this.cp, this.cp.classEntry("java/lang/Object"), this.longValueOf,
				type);
		code.invokestatic(JvmOperandTypeRuntime.self(this.cp, this.thisClassRef, JvmOperandTypeRuntime.TE_OF,
				JvmOperandTypeRuntime.TE_OF_DESC));
		code.aload(1);
		code.ldc(this.cp.stringEntry(OperandTypes.FUNNEL_TYPE));
		code.invokestatic(JvmOperandTypeRuntime.self(this.cp, this.thisClassRef, JvmOperandTypeRuntime.OP_TYPE_ERR,
				JvmOperandTypeRuntime.OP_TYPE_ERR_DESC));
		code.athrow();
	}

	/**
	 * Closes a socket stream helper whose whole body from {@code tryStart} is protected:
	 * an {@code IOException} reads {@code <operator>: <message>}, the interpreter's
	 * {@code SocketSupport} text.
	 */
	private void emitStreamFailure(MethodCode code, MethodCode.Label tryStart, int exSlot, String lead) {
		MethodCode.Label tryEnd = code.newBoundLabel();
		emitHostFailure(code, tryStart, tryEnd, exSlot, false, c -> c.ldc(this.cp.stringEntry(lead)));
	}

	/**
	 * Emits the handler that gives a listener's host failure the interpreter's text
	 * ({@code SocketSupport.listen}): {@code <lead><host or *>:<port>: <message>}. The
	 * protected range runs from {@code tryStart} to here.
	 */
	private void emitListenFailure(MethodCode code, MethodCode.Label tryStart, String lead, int hostSlot, int portSlot,
			int exSlot, boolean tls) {
		MethodCode.Label tryEnd = code.newBoundLabel();
		emitHostFailure(code, tryStart, tryEnd, exSlot, tls, c -> {
			c.ldc(this.cp.stringEntry(lead));
			emitHostPort(c, hostSlot, portSlot, true);
		});
	}

	/**
	 * Emits, at the end of a method whose protected range {@code tryStart..tryEnd} is
	 * complete, the handler that turns a host {@code IOException} (and, for TLS, a
	 * {@code GeneralSecurityException}) into {@code throw new RuntimeException(prefix +
	 * String.valueOf(e.getMessage()))} -- the interpreter's {@code SocketSupport}
	 * wrapping, so a refused connection reads the same on both. The handler uses locals
	 * {@code exSlot} (the exception) and {@code exSlot + 1} (the text).
	 * @param prefix pushes the prefix {@code String}
	 */
	private void emitHostFailure(MethodCode code, MethodCode.Label tryStart, MethodCode.Label tryEnd, int exSlot,
			boolean tls, java.util.function.Consumer<MethodCode> prefix) {
		MethodCode.Label handler = code.newBoundLabel();
		// The handler's frame records the caught exception as an Object.
		code.checkcast(this.cp.classEntry("java/lang/Throwable"));
		code.astore(exSlot);
		prefix.accept(code);
		code.aload(exSlot);
		code.invokevirtual(
				this.cp.methodRef(this.cp.classEntry("java/lang/Throwable"), "getMessage", "()Ljava/lang/String;"));
		code.invokestatic(this.cp.methodRef(this.stringClass, "valueOf", "(Ljava/lang/Object;)Ljava/lang/String;"));
		code.invokevirtual(this.stringConcat);
		code.astore(exSlot + 1);
		ClassEntry rte = this.cp.classEntry("java/lang/RuntimeException");
		code.new_(rte);
		code.dup();
		code.aload(exSlot + 1);
		code.invokespecial(this.cp.methodRef(rte, "<init>", "(Ljava/lang/String;)V"));
		code.athrow();
		code.exceptionCatch(tryStart, tryEnd, handler, this.cp.classEntry("java/io/IOException"));
		if (tls) {
			code.exceptionCatch(tryStart, tryEnd, handler,
					this.cp.classEntry("java/security/GeneralSecurityException"));
		}
	}

	/**
	 * With a lead {@code String} on the stack, appends {@code <host>:<port>: }. A
	 * {@code starIfNull} host that is null reads {@code *} (every interface).
	 */
	private void emitHostPort(MethodCode code, int hostSlot, int portSlot, boolean starIfNull) {
		code.aload(hostSlot);
		if (starIfNull) {
			MethodCode.Label named = code.newLabel();
			MethodCode.Label joined = code.newLabel();
			code.ifnonnull(named);
			code.ldc(this.cp.stringEntry("*"));
			code.goto_(joined);
			code.labelBinding(named);
			code.aload(hostSlot);
			code.labelBinding(joined);
		}
		code.invokevirtual(this.stringConcat);
		code.ldc(this.cp.stringEntry(":"));
		code.invokevirtual(this.stringConcat);
		code.iload(portSlot);
		code.invokestatic(this.cp.methodRef(this.stringClass, "valueOf", "(I)Ljava/lang/String;"));
		code.invokevirtual(this.stringConcat);
		code.ldc(this.cp.stringEntry(": "));
		code.invokevirtual(this.stringConcat);
	}

	/** Emits {@code Long.valueOf((long) <stack top int>)}. */
	private void emitBoxLong(MethodCode code) {
		code.i2l();
		code.invokestatic(this.longValueOf);
	}

}
