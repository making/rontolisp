package am.ik.jdbc.postgresql;

import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLNonTransientConnectionException;
import java.util.Locale;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

import org.jspecify.annotations.Nullable;

/**
 * TLS over a connection's socket, through {@code javax.net.ssl}: how the server's
 * certificate is checked for each {@code sslmode} (PostgreSQL documentation, "SSL
 * Support", the table of the modes).
 *
 * <p>
 * Only this class names {@code javax.net.ssl}. Where the program runs without it, the
 * statement of {@link #of} naming it throws {@link NoClassDefFoundError}, taken for a run
 * time that has no TLS, and no instance is made.
 */
final class Tls {

	/** The modes of {@code sslmode}, in the order of what they ask for. */
	enum Mode {

		/** Never TLS. */
		DISABLE,

		/**
		 * In the clear, and over TLS when the server refuses a connection in the clear.
		 */
		ALLOW,

		/** Over TLS when the server takes it, the certificate not checked. */
		PREFER,

		/** Over TLS, the certificate not checked. */
		REQUIRE,

		/** Over TLS, the certificate's chain checked up to a root the client trusts. */
		VERIFY_CA,

		/** As {@link #VERIFY_CA}, and the certificate names the host connected to. */
		VERIFY_FULL;

		boolean required() {
			return compareTo(REQUIRE) >= 0;
		}

		/** The mode as sslmode names it. */
		String text() {
			return name().toLowerCase(Locale.ROOT).replace('_', '-');
		}

		/**
		 * The mode a connection asks for: {@code sslmode}, else {@code ssl=true} (or
		 * {@code ssl} with no value) as {@code verify-full}, else {@code prefer}.
		 */
		static Mode of(Target target) throws SQLException {
			String mode = target.setting("sslmode");
			if (mode != null) {
				return switch (mode) {
					case "disable" -> DISABLE;
					case "allow" -> ALLOW;
					case "prefer" -> PREFER;
					case "require" -> REQUIRE;
					case "verify-ca" -> VERIFY_CA;
					case "verify-full" -> VERIFY_FULL;
					default -> throw new SQLException("The sslmode " + mode + " is none of disable, allow, prefer, "
							+ "require, verify-ca and verify-full", "08001");
				};
			}
			String ssl = target.setting("ssl");
			if (ssl == null || ssl.equals("false")) {
				return PREFER;
			}
			if (ssl.isEmpty() || ssl.equals("true")) {
				return VERIFY_FULL;
			}
			throw new SQLException("The setting ssl is neither true nor false: " + ssl, "08001");
		}

	}

	private final SSLContext context;

	private final boolean identified;

	private Tls(SSLContext context, Target target, Mode mode) throws GeneralSecurityException, SQLException {
		context.init(null,
				mode.compareTo(Mode.VERIFY_CA) >= 0 ? trusted(target) : new TrustManager[] { new AnyCertificate() },
				null);
		this.context = context;
		this.identified = mode == Mode.VERIFY_FULL;
	}

	/**
	 * What TLS a connection uses.
	 * @return {@code null} where the run time has no {@code javax.net.ssl}, unless the
	 * mode requires TLS
	 */
	static @Nullable Tls of(Target target, Mode mode) throws SQLException {
		for (String setting : new String[] { "sslcert", "sslkey", "sslfactory", "sslhostnameverifier" }) {
			if (target.setting(setting) != null) {
				throw Failures.unsupported("The setting " + setting);
			}
		}
		try {
			// One statement names javax.net.ssl on the way to a Tls: where the run time
			// lacks it, that statement throws and nothing of this class is made.
			return new Tls(SSLContext.getInstance("TLS"), target, mode);
		}
		catch (GeneralSecurityException ex) {
			throw new SQLNonTransientConnectionException("TLS cannot be set up: " + ex.getMessage(), "08001", ex);
		}
		catch (NoClassDefFoundError ex) {
			if (mode.required()) {
				throw new SQLFeatureNotSupportedException("A connection over TLS (sslmode=" + mode.text()
						+ ") needs javax.net.ssl, which this run time lacks", "0A000", ex);
			}
			return null;
		}
	}

	/**
	 * Turns a connected socket into a TLS one, the handshake done.
	 */
	Socket wrap(Socket socket, String host, int port) throws IOException {
		SSLSocket secured = (SSLSocket) this.context.getSocketFactory().createSocket(socket, host, port, true);
		if (this.identified) {
			SSLParameters parameters = secured.getSSLParameters();
			parameters.setEndpointIdentificationAlgorithm("HTTPS");
			secured.setSSLParameters(parameters);
		}
		secured.startHandshake();
		return secured;
	}

	/**
	 * The channel binding {@code tls-server-end-point} (RFC 5929, 4.1): the hash of the
	 * server's certificate, by the hash of its signature, SHA-256 for MD5 and SHA-1.
	 * @return {@code null} for a signature whose name tells no hash (RSASSA-PSS, EdDSA)
	 */
	byte @Nullable [] endPoint(Socket socket) throws IOException {
		Certificate[] chain = ((SSLSocket) socket).getSession().getPeerCertificates();
		if (chain.length == 0 || !(chain[0] instanceof X509Certificate certificate)) {
			return null;
		}
		String signature = certificate.getSigAlgName().toUpperCase(Locale.ROOT);
		int with = signature.indexOf("WITH");
		if (with <= 0) {
			return null;
		}
		String hash = signature.substring(0, with);
		if (hash.equals("MD5") || hash.equals("SHA1")) {
			hash = "SHA256";
		}
		if (!hash.startsWith("SHA") || hash.startsWith("SHA-")) {
			return null;
		}
		try {
			return MessageDigest.getInstance("SHA-" + hash.substring(3)).digest(certificate.getEncoded());
		}
		catch (GeneralSecurityException ex) {
			return null;
		}
	}

	// The roots of sslrootcert, PEM certificates; "system" is the run time's own.
	private static TrustManager[] trusted(Target target) throws GeneralSecurityException, SQLException {
		TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
		String named = target.setting("sslrootcert");
		if ("system".equals(named)) {
			factory.init((KeyStore) null);
			return factory.getTrustManagers();
		}
		Path file = named != null ? Path.of(named) : defaultRoot();
		KeyStore roots = KeyStore.getInstance(KeyStore.getDefaultType());
		try {
			roots.load(null, null);
			int count = 0;
			try (InputStream in = Files.newInputStream(file)) {
				for (Certificate root : CertificateFactory.getInstance("X.509").generateCertificates(in)) {
					roots.setCertificateEntry("root" + count++, root);
				}
			}
			if (count == 0) {
				throw new SQLNonTransientConnectionException("The file of root certificates " + file + " holds none",
						"08001");
			}
		}
		catch (IOException ex) {
			throw new SQLNonTransientConnectionException(
					"The root certificates cannot be read from " + file + " (the setting sslrootcert): "
							+ (ex instanceof NoSuchFileException ? "no such file" : ex.getMessage()),
					"08001", ex);
		}
		factory.init(roots);
		return factory.getTrustManagers();
	}

	// ~/.postgresql/root.crt, on Windows %APPDATA%\postgresql\root.crt (libpq's and
	// pgjdbc's documentation).
	private static Path defaultRoot() {
		String appData = System.getenv("APPDATA");
		if (System.getProperty("os.name", "").startsWith("Windows") && appData != null) {
			return Path.of(appData, "postgresql", "root.crt");
		}
		return Path.of(System.getProperty("user.home", ""), ".postgresql", "root.crt");
	}

	/**
	 * The trust of {@code sslmode} require, prefer and allow: a server's certificate is
	 * taken as it is (PostgreSQL documentation, "SSL Support", the table of the modes: no
	 * protection from a man in the middle).
	 */
	private static final class AnyCertificate implements X509TrustManager {

		@Override
		public void checkClientTrusted(X509Certificate[] chain, String authType) {
		}

		@Override
		public void checkServerTrusted(X509Certificate[] chain, String authType) {
		}

		@Override
		public X509Certificate[] getAcceptedIssuers() {
			return new X509Certificate[0];
		}

	}

}
