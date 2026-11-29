package am.ik.jdbc.postgresql;

import java.security.cert.X509Certificate;

import javax.net.ssl.X509TrustManager;

/**
 * The trust of {@code sslmode} require, prefer and allow: a server's certificate is taken
 * as it is (PostgreSQL documentation, "SSL Support", the table of the modes: no
 * protection from a man in the middle).
 *
 * <p>
 * A class of its own: where the run time lacks {@code javax.net.ssl}, a class
 * implementing one of its interfaces is not there, and a nested class would take
 * {@link Tls} with it.
 */
final class AnyCertificate implements X509TrustManager {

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
