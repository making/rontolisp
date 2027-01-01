package am.ik.jdbc.postgresql;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.StringReader;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.sql.Array;
import java.sql.BatchUpdateException;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.Date;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLClientInfoException;
import java.sql.SQLDataException;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.SQLInvalidAuthorizationSpecException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLSyntaxErrorException;
import java.sql.SQLTimeoutException;
import java.sql.SQLTransactionRollbackException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Calendar;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The driver against a PostgreSQL 17 in Docker, with a role for each authentication
 * method the server has, and one it takes over TLS alone. Where the JDBC specification
 * leaves an answer open, the same statements are asked through pgjdbc beside it, and each
 * difference is a line of {@link #whatAValueOfEachTypeReadsAsBesidePgjdbc()}.
 */
@Testcontainers(disabledWithoutDocker = true)
class PostgresDriverTest {

	// One rule a role, so a login succeeds only through the method under test.
	private static final String HBA_CONF = """
			local     all all       trust
			hostssl   all tlsuser   all scram-sha-256
			hostnossl all tlsuser   all reject
			host    all trustuser all trust
			host    all passuser  all password
			host    all md5user   all md5
			host    all all       all scram-sha-256
			""";

	private static final String INIT_SQL = """
			SET password_encryption = 'md5';
			CREATE USER md5user PASSWORD 'md5pw';
			SET password_encryption = 'scram-sha-256';
			CREATE USER trustuser PASSWORD 'trustpw';
			CREATE USER passuser  PASSWORD 'passpw';
			CREATE USER scramuser PASSWORD 'scrampw';
			CREATE USER tlsuser   PASSWORD 'tlspw';
			GRANT CREATE ON SCHEMA public TO PUBLIC;
			""";

	// The server's certificate, for localhost, and one of nobody's; each a PEM text of
	// the certificate and one of its key.
	private static final String[] SERVER = certificate("server");

	private static final String[] OTHER = certificate("other");

	@Container
	private static final GenericContainer<?> POSTGRES = new GenericContainer<>(
			DockerImageName.parse("postgres:17-alpine"))
		.withExposedPorts(5432)
		.withEnv("POSTGRES_PASSWORD", "postgres")
		.withCopyToContainer(Transferable.of(HBA_CONF), "/etc/postgresql/pg_hba.conf")
		.withCopyToContainer(Transferable.of(INIT_SQL), "/docker-entrypoint-initdb.d/10-roles.sql")
		.withCopyToContainer(Transferable.of(SERVER[0]), "/etc/postgresql/server.crt")
		.withCopyToContainer(Transferable.of(SERVER[1]), "/etc/postgresql/server.key")
		// The server takes a key its own user alone may read.
		.withCommand("sh", "-c",
				"install -o postgres -m 600 /etc/postgresql/server.key /var/lib/postgresql/server.key"
						+ " && exec docker-entrypoint.sh postgres -c hba_file=/etc/postgresql/pg_hba.conf"
						+ " -c ssl=on -c ssl_cert_file=/etc/postgresql/server.crt"
						+ " -c ssl_key_file=/var/lib/postgresql/server.key")
		// Twice: once for the server that runs the init script, once for the one that
		// stays.
		.waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

	private static TimeZone zone;

	// The wall of the program is not the server's (UTC), so a value that crosses it
	// shows.
	@BeforeAll
	static void aWallOfItsOwn() {
		zone = TimeZone.getDefault();
		TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"));
	}

	@AfterAll
	static void theWallAsItWas() {
		TimeZone.setDefault(zone);
	}

	private static String url() {
		return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/postgres";
	}

	// A self-signed certificate for localhost (RSA, SHA256withRSA) made by the JDK's
	// keytool, and its key: PEM texts.
	private static String[] certificate(String alias) {
		try {
			Path store = Files.createTempDirectory("tls").resolve(alias + ".p12");
			Process keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
					"-genkeypair", "-alias", alias, "-keyalg", "RSA", "-keysize", "2048", "-sigalg", "SHA256withRSA",
					"-dname", "CN=localhost", "-ext", "SAN=dns:localhost", "-validity", "7", "-storetype", "PKCS12",
					"-keystore", store.toString(), "-storepass", "secret", "-keypass", "secret")
				.redirectErrorStream(true)
				.start();
			String said = new String(keytool.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
			assertThat(keytool.waitFor()).as(said).isZero();
			KeyStore keys = KeyStore.getInstance("PKCS12");
			try (InputStream in = Files.newInputStream(store)) {
				keys.load(in, "secret".toCharArray());
			}
			Base64.Encoder pem = Base64.getMimeEncoder(64, new byte[] { '\n' });
			return new String[] {
					"-----BEGIN CERTIFICATE-----\n" + pem.encodeToString(keys.getCertificate(alias).getEncoded())
							+ "\n-----END CERTIFICATE-----\n",
					"-----BEGIN PRIVATE KEY-----\n"
							+ pem.encodeToString(keys.getKey(alias, "secret".toCharArray()).getEncoded())
							+ "\n-----END PRIVATE KEY-----\n" };
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	// A file of a certificate, for sslrootcert.
	private static String root(String[] certificate) throws Exception {
		Path file = Files.createTempFile("root", ".crt");
		Files.writeString(file, certificate[0]);
		return file.toString();
	}

	// Whether the connection is over TLS, as the server says.
	private static boolean secured(Connection connection) throws SQLException {
		return one(connection, "select ssl from pg_stat_ssl where pid = pg_backend_pid()").equals("t");
	}

	private static Connection connect(Driver driver, String user, String password) throws SQLException {
		Properties info = new Properties();
		info.setProperty("user", user);
		if (password != null) {
			info.setProperty("password", password);
		}
		return driver.connect(url(), info);
	}

	private static Connection connect(String user, String password) throws SQLException {
		return connect(new PostgresDriver(), user, password);
	}

	private static Connection connect() throws SQLException {
		return connect("scramuser", "scrampw");
	}

	private static String one(Connection connection, String sql) throws SQLException {
		try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
			assertThat(rows.next()).isTrue();
			return rows.getString(1);
		}
	}

	// Logins.

	@Test
	void aLoginByEachMethod() throws Exception {
		String[][] logins = { { "trustuser", null }, { "passuser", "passpw" }, { "md5user", "md5pw" },
				{ "scramuser", "scrampw" } };
		for (String[] login : logins) {
			try (Connection connection = connect(login[0], login[1])) {
				assertThat(one(connection, "select current_user")).isEqualTo(login[0]);
				assertThat(connection.isValid(5)).isTrue();
			}
		}
		// Each sslmode as the table of the modes has it, beside pgjdbc: tlsuser is taken
		// over
		// TLS alone, trustuser either way; neither driver checks the certificate below
		// verify-ca.
		String port = ":" + POSTGRES.getMappedPort(5432) + "/postgres?";
		String[][] modes = { { "disable", "false", "refused" }, { "allow", "false", "true" },
				{ "prefer", "true", "true" }, { "require", "true", "true" } };
		for (Driver driver : new Driver[] { new PostgresDriver(), new org.postgresql.Driver() }) {
			for (String[] mode : modes) {
				String url = "jdbc:postgresql://localhost" + port + "sslmode=" + mode[0];
				try (Connection either = driver.connect(url + "&user=trustuser", new Properties())) {
					assertThat(secured(either)).as(driver + " " + mode[0]).isEqualTo(Boolean.parseBoolean(mode[1]));
				}
				if (mode[2].equals("refused")) {
					assertThatThrownBy(() -> driver.connect(url + "&user=tlsuser&password=tlspw", new Properties()))
						.as(mode[0])
						.isInstanceOf(SQLException.class)
						.hasMessageContaining("no encryption");
				}
				else {
					try (Connection tls = driver.connect(url + "&user=tlsuser&password=tlspw", new Properties())) {
						assertThat(secured(tls)).as(driver + " " + mode[0]).isTrue();
					}
				}
			}
			// The chain checked up to the root named, and the name of the host; ssl=true
			// is verify-full.
			String server = root(SERVER);
			for (String url : new String[] { "localhost" + port + "sslmode=verify-ca",
					"127.0.0.1" + port + "sslmode=verify-ca", "localhost" + port + "sslmode=verify-full",
					"localhost" + port + "ssl=true", "localhost" + port + "sslmode=require&channelBinding=require" }) {
				try (Connection tls = driver.connect(
						"jdbc:postgresql://" + url + "&user=tlsuser&password=tlspw&sslrootcert=" + server,
						new Properties())) {
					assertThat(secured(tls)).as(url).isTrue();
				}
			}
			for (String url : new String[] { "localhost" + port + "sslmode=verify-ca&sslrootcert=" + root(OTHER),
					"127.0.0.1" + port + "sslmode=verify-full&sslrootcert=" + server }) {
				assertThatThrownBy(() -> driver.connect("jdbc:postgresql://" + url + "&user=tlsuser&password=tlspw",
						new Properties()))
					.as(url)
					.isInstanceOf(SQLException.class)
					.hasFieldOrPropertyWithValue("SQLState", driver instanceof PostgresDriver ? "08001" : "08006");
			}
		}
		// What only this driver says: a root file that is not there, a mode nobody has,
		// a client's certificate, a binding asked of a connection in the clear.
		for (String query : new String[] { "sslmode=verify-ca&sslrootcert=/nowhere/root.crt", "sslmode=sure",
				"sslmode=require&sslcert=/nowhere/client.crt", "ssl=yes" }) {
			assertThatThrownBy(() -> new PostgresDriver().connect(url() + "?user=tlsuser&" + query, null)).as(query)
				.isInstanceOf(SQLException.class)
				.hasFieldOrPropertyWithValue("SQLState", query.contains("sslcert") ? "0A000" : "08001");
		}
		assertThatThrownBy(() -> new PostgresDriver()
			.connect(url() + "?user=scramuser&password=scrampw&sslmode=disable&channelBinding=require", null))
			.isInstanceOf(SQLInvalidAuthorizationSpecException.class)
			.hasMessageContaining("channelBinding=require");
		for (String user : new String[] { "passuser", "md5user", "scramuser" }) {
			assertThatThrownBy(() -> connect(user, "wrong")).as(user)
				.isInstanceOf(SQLInvalidAuthorizationSpecException.class)
				.hasFieldOrPropertyWithValue("SQLState", "28P01");
			assertThatThrownBy(() -> connect(user, null)).as(user)
				.isInstanceOf(SQLInvalidAuthorizationSpecException.class)
				.hasMessageContaining("password");
		}
		// A data source makes a connection with what is set on it, or with the user
		// given.
		PostgresDataSource source = new PostgresDataSource();
		source.setUrl(url());
		source.setUser("scramuser");
		source.setPassword("scrampw");
		source.setLoginTimeout(5);
		try (Connection made = source.getConnection(); Connection other = source.getConnection("md5user", "md5pw")) {
			assertThat(one(made, "select current_user")).isEqualTo("scramuser");
			assertThat(one(other, "select current_user")).isEqualTo("md5user");
		}
		source.setUrl("jdbc:other://localhost/db");
		assertThatThrownBy(source::getConnection).hasFieldOrPropertyWithValue("SQLState", "08001");
		// The driver is found through its services file, and takes its URLs alone.
		assertThat(DriverManager.drivers()).anyMatch(driver -> driver instanceof PostgresDriver);
		assertThat(new PostgresDriver().connect("jdbc:other://localhost/db", new Properties())).isNull();
		try (Connection named = new PostgresDriver()
			.connect(url() + "?user=trustuser&ApplicationName=the%20test&sslmode=prefer", null)) {
			assertThat(one(named, "show application_name")).isEqualTo("the test");
			assertThat(named.getClientInfo("ApplicationName")).isEqualTo("the test");
			named.setClientInfo("ApplicationName", "it's \\ renamed");
			assertThat(one(named, "show application_name")).isEqualTo("it's \\ renamed");
			assertThat(named.getClientInfo().getProperty("ApplicationName")).isEqualTo("it's \\ renamed");
			assertThatThrownBy(() -> named.setClientInfo("Other", "x")).isInstanceOf(SQLClientInfoException.class);
		}
	}

	@Test
	void aPasswordOutsideAsciiIsPreparedAsTheServerPreparesIt() throws Exception {
		// What the server derived its verifier from is its own preparation of each: a
		// login succeeds only where the driver's is the same.
		String[] passwords = {
				// Normalized: a full-width letter, a Roman numeral, a soft hyphen, an
				// ideographic space.
				"pａssⅨ­　word",
				// A zero-width space is in the table of spaces and in the one mapped to
				// nothing.
				"zero​width",
				// Japanese, which normalization leaves as it is.
				"パスワード",
				// Prohibited (a code point Unicode 3.2 leaves unassigned): used as given.
				"tea🍵ａ", "bell\u0007ａ",
				// A tone mark the normalization replaces before the prohibition is looked
				// at.
				"tonè" };
		try (Connection admin = connect("postgres", "postgres"); Statement statement = admin.createStatement()) {
			for (int i = 0; i < passwords.length; i++) {
				statement.execute("create user prepared" + i + " password '" + passwords[i] + "'");
			}
		}
		for (int i = 0; i < passwords.length; i++) {
			try (Connection connection = connect("prepared" + i, passwords[i])) {
				assertThat(one(connection, "select current_user")).as(passwords[i]).isEqualTo("prepared" + i);
			}
		}
		// The first one's normal form logs in too, since both sides prepare.
		try (Connection connection = connect("prepared0", "passIX word")) {
			assertThat(connection.isValid(5)).isTrue();
		}
	}

	// Values.

	@Test
	void aValueOfEachTypeIsWrittenAndRead() throws Exception {
		try (Connection connection = connect(); Statement statement = connection.createStatement()) {
			statement.execute("""
					create temporary table kinds (id int primary key, flag boolean, tiny smallint, whole integer,
						large bigint, single real, twice double precision, exact numeric(12, 3), name varchar(40),
						body text, raw bytea, day date, clock time, wall timestamp, moment timestamptz, key uuid,
						document jsonb)""");
			String body = "お茶🍵 ".repeat(4000);
			byte[] raw = new byte[20000];
			for (int i = 0; i < raw.length; i++) {
				raw[i] = (byte) i;
			}
			UUID key = UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e");
			Timestamp wall = Timestamp.valueOf("2026-11-22 08:06:00.123456");
			try (PreparedStatement insert = connection
				.prepareStatement("insert into kinds values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
				insert.setInt(1, 1);
				insert.setBoolean(2, true);
				insert.setShort(3, (short) -7);
				insert.setInt(4, Integer.MIN_VALUE);
				insert.setLong(5, Long.MAX_VALUE);
				insert.setFloat(6, 1.5f);
				insert.setDouble(7, -2.5e-300);
				insert.setBigDecimal(8, new BigDecimal("123456789.125"));
				insert.setString(9, "it's");
				insert.setCharacterStream(10, new StringReader(body));
				insert.setBinaryStream(11, new ByteArrayInputStream(raw));
				insert.setDate(12, Date.valueOf("2026-11-22"));
				insert.setTime(13, Time.valueOf("08:06:59"));
				insert.setTimestamp(14, wall);
				insert.setTimestamp(15, wall);
				insert.setObject(16, key);
				insert.setObject(17, "{\"a\": [1, 2]}", Types.OTHER);
				assertThat(insert.executeUpdate()).isEqualTo(1);
				// The same row through setObject, and a row of NULLs.
				insert.setObject(1, 2);
				insert.setObject(2, Boolean.FALSE);
				insert.setObject(3, (short) 7);
				insert.setObject(4, 42);
				insert.setObject(5, 42L);
				insert.setObject(6, Float.NaN);
				insert.setObject(7, Double.POSITIVE_INFINITY);
				insert.setObject(8, new BigDecimal("-0.5"));
				insert.setObject(9, "");
				insert.setObject(10, body, Types.LONGVARCHAR);
				insert.setObject(11, new byte[0]);
				insert.setObject(12, LocalDate.of(-43, 3, 15));
				insert.setObject(13, LocalTime.of(23, 59, 59, 999_999_000));
				insert.setObject(14, LocalDateTime.of(1999, 12, 31, 23, 59, 59));
				insert.setObject(15, OffsetDateTime.of(1999, 12, 31, 23, 59, 59, 0, ZoneOffset.ofHours(-8)));
				insert.setObject(16, key.toString(), Types.OTHER);
				insert.setNull(17, Types.OTHER);
				assertThat(insert.executeUpdate()).isEqualTo(1);
				// A timestamp written on a calendar's wall is the same instant, eight
				// hours earlier there.
				insert.setInt(1, 4);
				Calendar utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
				insert.setTimestamp(14, wall, utc);
				insert.setTimestamp(15, wall, utc);
				insert.setDate(12, Date.valueOf("2026-11-22"), utc);
				insert.setTime(13, Time.valueOf("08:06:59"), utc);
				assertThat(insert.executeUpdate()).isEqualTo(1);
				insert.clearParameters();
				insert.setInt(1, 3);
				assertThatThrownBy(insert::executeUpdate).isInstanceOf(SQLException.class)
					.hasMessageContaining("parameter 2");
				for (int parameter = 2; parameter <= 17; parameter++) {
					insert.setObject(parameter, null);
				}
				assertThat(insert.executeUpdate()).isEqualTo(1);
			}
			try (ResultSet rows = statement.executeQuery("select * from kinds order by id")) {
				assertThat(rows.next()).isTrue();
				assertThat(rows.getBoolean("flag")).isTrue();
				assertThat(rows.getShort("tiny")).isEqualTo((short) -7);
				assertThat(rows.getInt("WHOLE")).isEqualTo(Integer.MIN_VALUE);
				assertThat(rows.getLong("large")).isEqualTo(Long.MAX_VALUE);
				assertThat(rows.getFloat("single")).isEqualTo(1.5f);
				assertThat(rows.getDouble("twice")).isEqualTo(-2.5e-300);
				assertThat(rows.getBigDecimal("exact")).isEqualTo(new BigDecimal("123456789.125"));
				assertThat(rows.getString("name")).isEqualTo("it's");
				assertThat(rows.getString("body")).isEqualTo(body);
				assertThat(rows.getBytes("raw")).isEqualTo(raw);
				assertThat(rows.getDate("day")).isEqualTo(Date.valueOf("2026-11-22"));
				assertThat(rows.getTime("clock")).isEqualTo(Time.valueOf("08:06:59"));
				// The timestamp is the same instant in both columns, whatever wall the
				// server keeps.
				assertThat(rows.getTimestamp("wall")).isEqualTo(wall);
				assertThat(rows.getTimestamp("moment")).isEqualTo(wall);
				assertThat(rows.getString("wall")).isEqualTo("2026-11-22 08:06:00.123456");
				assertThat(rows.getString("moment")).isEqualTo("2026-11-21 23:06:00.123456+00");
				assertThat(rows.getObject("moment", OffsetDateTime.class).toInstant()).isEqualTo(wall.toInstant());
				assertThat(rows.getObject("moment", Instant.class)).isEqualTo(wall.toInstant());
				assertThat(rows.getObject("wall", LocalDateTime.class)).isEqualTo(wall.toLocalDateTime());
				// On a calendar's wall: the column with no time zone is read there, the
				// instant is not.
				Calendar utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
				assertThat(rows.getTimestamp("wall", utc))
					.isEqualTo(Timestamp.from(Instant.parse("2026-11-22T08:06:00.123456Z")));
				assertThat(rows.getTimestamp("moment", utc)).isEqualTo(wall);
				assertThat(rows.getDate("day", utc).getTime())
					.isEqualTo(Instant.parse("2026-11-22T00:00:00Z").toEpochMilli());
				assertThat(rows.getTime("clock", utc).getTime()).isEqualTo(Time.valueOf("17:06:59").getTime());
				assertThat(rows.getObject("key")).isEqualTo(key);
				assertThat(rows.getString("document")).isEqualTo("{\"a\": [1, 2]}");
				// A number read as another kind of number: a fraction is cut off, a value
				// out of range refused.
				assertThat(rows.getInt("exact")).isEqualTo(123456789);
				assertThat(rows.getLong("flag")).isEqualTo(1);
				assertThat(rows.getBoolean("id")).isTrue();
				assertThat(rows.getDouble("whole")).isEqualTo((double) Integer.MIN_VALUE);
				assertThatThrownBy(() -> rows.getInt("large")).isInstanceOf(SQLException.class)
					.hasFieldOrPropertyWithValue("SQLState", "22003");
				assertThatThrownBy(() -> rows.getInt("name")).isInstanceOf(SQLDataException.class);
				assertThatThrownBy(() -> rows.getString("nowhere")).hasFieldOrPropertyWithValue("SQLState", "42703");
				assertThatThrownBy(() -> rows.getString(18)).hasFieldOrPropertyWithValue("SQLState", "42703");

				assertThat(rows.next()).isTrue();
				assertThat(rows.getBoolean(2)).isFalse();
				assertThat(rows.getObject(3)).isEqualTo(7);
				assertThat(rows.getObject(5)).isEqualTo(42L);
				assertThat(rows.getFloat(6)).isNaN();
				assertThat(rows.getObject(7)).isEqualTo(Double.POSITIVE_INFINITY);
				assertThat(rows.getObject(8)).isEqualTo(new BigDecimal("-0.500"));
				assertThat(rows.getString(9)).isEmpty();
				assertThat(rows.getBytes(11)).isEmpty();
				assertThat(rows.getObject(12, LocalDate.class)).isEqualTo(LocalDate.of(-43, 3, 15));
				assertThat(rows.getString(12)).isEqualTo("0044-03-15 BC");
				assertThat(rows.getObject(13, LocalTime.class)).isEqualTo(LocalTime.of(23, 59, 59, 999_999_000));
				assertThat(rows.getObject(14)).isEqualTo(Timestamp.valueOf("1999-12-31 23:59:59"));
				assertThat(rows.getObject(15, OffsetDateTime.class).toInstant())
					.isEqualTo(Instant.parse("2000-01-01T07:59:59Z"));
				assertThat(rows.getObject(16, UUID.class)).isEqualTo(key);

				assertThat(rows.next()).isTrue();
				for (int column = 2; column <= 17; column++) {
					assertThat(rows.getObject(column)).as("column %d", column).isNull();
					assertThat(rows.wasNull()).isTrue();
				}
				assertThat(rows.getInt(4)).isZero();
				assertThat(rows.getBoolean(2)).isFalse();
				assertThat(rows.getInt(1)).isEqualTo(3);
				assertThat(rows.wasNull()).isFalse();
				assertThat(rows.next()).isTrue();
				assertThat(rows.getString("wall")).isEqualTo("2026-11-21 23:06:00.123456");
				assertThat(rows.getTimestamp("moment")).isEqualTo(wall);
				assertThat(rows.getString("day")).isEqualTo("2026-11-21");
				assertThat(rows.getString("clock")).isEqualTo("23:06:59");
				assertThat(rows.next()).isFalse();
				assertThatThrownBy(() -> rows.getInt(1)).hasFieldOrPropertyWithValue("SQLState", "24000");
			}
			// An array's parts are counted from 1 whatever its bounds are; one of another
			// class is taken by its elements.
			Array foreign = (Array) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { Array.class },
					(proxy, method, arguments) -> method.getName().equals("getArray") ? new int[] { 7, 8 } : "int4");
			try (PreparedStatement select = connection
				.prepareStatement("select ?, '[5:8]={10,NULL,30,40}'::int[], 1")) {
				select.setArray(1, foreign);
				try (ResultSet rows = select.executeQuery()) {
					assertThat(rows.next()).isTrue();
					assertThat(rows.getArray(1).getArray()).isEqualTo(new Integer[] { 7, 8 });
					Array array = rows.getArray(2);
					assertThat(array.getArray(2, 2)).isEqualTo(new Integer[] { null, 30 });
					assertThat(array.getArray(4, 9)).isEqualTo(new Integer[] { 40 });
					assertThatThrownBy(() -> array.getArray(0, 1)).hasFieldOrPropertyWithValue("SQLState", "2202E");
					assertThatThrownBy(() -> array.getArray(Map.of("int4", String.class)))
						.isInstanceOf(SQLFeatureNotSupportedException.class);
					assertThat(rows(array.getResultSet(3, 1)))
						.isEqualTo(List.of(List.of("INDEX", "VALUE"), List.of("3", "30")));
					array.free();
					assertThatThrownBy(array::getArray).hasFieldOrPropertyWithValue("SQLState", "HY010");
					assertThatThrownBy(() -> rows.getArray(3)).isInstanceOf(SQLDataException.class);
				}
				assertThatThrownBy(() -> select.setObject(1, new Object[] { new Object() }))
					.isInstanceOf(SQLFeatureNotSupportedException.class);
			}
			assertThatThrownBy(() -> connection.createArrayOf("no_type", new Object[0]))
				.hasFieldOrPropertyWithValue("SQLState", "42704");
		}
	}

	/**
	 * Literals of the server's types read through this driver and through pgjdbc: the
	 * text, the class of {@code getObject} and the constant of {@link Types} are the same
	 * but where a line of {@code differences} says what each answers; so are an array's
	 * elements, and an array the program made as the server takes it.
	 */
	@Test
	void whatAValueOfEachTypeReadsAsBesidePgjdbc() throws Exception {
		String[] literals = { "true", "'7'::smallint", "42", "9000000000", "1.5::real", "2.5::float8",
				"12.50::numeric(6,2)", "'a'::varchar(3)", "'b'::text", "'c'::char(2)", "'\\x0102'::bytea",
				"date '2026-11-22'", "time '08:06:59.5'", "timestamp '2026-11-22 08:06:00.25'",
				"timestamptz '2026-11-22 08:06:00+09'", "timetz '08:06:59+09'",
				"'0f8fad5b-d9cb-469f-a165-70867728950e'::uuid", "'{\"a\": 1}'::jsonb", "interval '1 day'", "null",
				"'x'::name", "'1'::oid", "''::xml", "'1 2'::int2vector", "'{1,NULL}'::int[]", "'{t,f,NULL}'::bool[]",
				"'{1,NULL}'::int2[]", "'{9000000000}'::int8[]", "'{1.5,NaN}'::float4[]", "'{1e300}'::float8[]",
				"'{1.50,NULL}'::numeric[]", "'{a,NULL,\"b c\",\"\",\"NULL\",\"q\\\"q\",\"b\\\\s\",\"{,}\"}'::text[]",
				"'{a}'::varchar[]", "'{a}'::char(2)[]", "'{a}'::name[]", "'{a}'::\"char\"[]",
				"array['\\x0102'::bytea, null]", "'{2026-11-22}'::date[]", "'{08:06:59.5}'::time[]",
				"'{08:06:59+09}'::timetz[]", "array[timestamp '2026-11-22 08:06:00.25']",
				"array[timestamptz '2026-11-22 08:06:00+09']", "'{0f8fad5b-d9cb-469f-a165-70867728950e}'::uuid[]",
				"array['{\"a\": [1, 2]}'::jsonb]", "array['{\"a\": 1}'::json]", "array['<a/>'::xml]", "'{1,2}'::oid[]",
				"'{}'::int[]", "null::int[]", "'{{1,2},{3,NULL}}'::int[]", "'{{{a},{\"{b}\"}},{{c},{NULL}}}'::text[]",
				"'[2:3][-1:0]={{1,2},{3,4}}'::int[]", "'{(1,1),(0,0);(3,3),(2,2)}'::box[]",
				"'{sad,\"so,so\"}'::mood[]" };
		List<String> differences = new ArrayList<>();
		String sql = "select " + String.join(", ", literals);
		try (Connection here = connect();
				Connection there = connect(new org.postgresql.Driver(), "scramuser", "scrampw");
				Statement mine = here.createStatement();
				Statement theirs = there.createStatement()) {
			// The two sessions show a time with a time zone on the same wall.
			theirs.execute("set timezone = 'UTC'");
			mine.execute("create type mood as enum ('sad', 'so,so')");
			try (ResultSet a = mine.executeQuery(sql); ResultSet b = theirs.executeQuery(sql)) {
				assertThat(a.next() && b.next()).isTrue();
				ResultSetMetaData described = a.getMetaData();
				ResultSetMetaData theirDescription = b.getMetaData();
				for (int column = 1; column <= literals.length; column++) {
					String what = literals[column - 1];
					compare(differences, what + " text", a.getString(column), b.getString(column));
					compare(differences, what + " class", className(a.getObject(column)),
							className(b.getObject(column)));
					compare(differences, what + " type", described.getColumnType(column),
							theirDescription.getColumnType(column));
					compare(differences, what + " type name", described.getColumnTypeName(column),
							theirDescription.getColumnTypeName(column));
					if (a.getObject(column) instanceof java.util.Date || a.getObject(column) instanceof Number
							|| a.getObject(column) instanceof Boolean || a.getObject(column) instanceof UUID) {
						compare(differences, what + " value", a.getObject(column), b.getObject(column));
					}
					if (a.getObject(column) instanceof Array array) {
						Array other = b.getArray(column);
						compare(differences, what + " elements' type",
								array.getBaseType() + " " + array.getBaseTypeName(),
								other.getBaseType() + " " + other.getBaseTypeName());
						compare(differences, what + " elements", shown(array.getArray()), shown(other.getArray()));
						// (pgjdbc writes an inner array's elements in quotes.)
						compare(differences, what + " rows", rows(array.getResultSet()).toString().replace("\"", ""),
								rows(other.getResultSet()).toString().replace("\"", ""));
						assertThat(a.getObject(column, Array.class)).hasToString(a.getString(column));
					}
					// As an Object it is the same, but for an array of a type only the
					// server knows, which is not asked then.
					if (!what.endsWith("::mood[]") && !what.endsWith("::box[]")) {
						assertThat(className(a.getObject(column, Object.class)))
							.isEqualTo(className(a.getObject(column)));
					}
				}
				assertThatThrownBy(() -> a.getObject(1, Array.class)).isInstanceOf(SQLDataException.class);
			}
			// An array of the program's, as the server takes it: made by the name of its
			// elements' type, or given to setObject as it is.
			Timestamp wall = Timestamp.valueOf("2026-11-22 08:06:00.25");
			Object[][] made = { { "int4", new Integer[] { 1, null } }, { "integer", new Integer[] { 1 } },
					{ "bigint", new Long[] { 1L } }, { "smallint", new Short[] { 1 } },
					{ "real", new Float[] { 1.5f } }, { "double precision", new Double[] { 1.5, Double.NaN } },
					{ "boolean", new Boolean[] { true } }, { "decimal", new BigDecimal[] { new BigDecimal("1E+3") } },
					{ "text", new String[] { "a", "" } },
					{ "character varying", new String[] { "a", null, "", "b c", "q\"q", "b\\s", "{,}", "NULL" } },
					{ "bytea", new byte[][] { { 1, 2 }, {} } }, { "date", new Date[] { Date.valueOf("2026-11-22") } },
					{ "time", new Time[] { Time.valueOf("08:06:59") } }, { "timestamp", new Timestamp[] { wall } },
					{ "timestamptz", new Timestamp[] { wall } }, { "uuid", new UUID[] { new UUID(1, 2) } },
					{ "jsonb", new String[] { "{\"a\": 1}" } }, { "mood", new String[] { "so,so" } },
					{ "box", new String[] { "(1,1),(0,0)", "(3,3),(2,2)" } }, { "int4", new Integer[0] },
					{ "int4", new Integer[][] { { 1, 2 }, { 3, null } } } };
			for (Object[] array : made) {
				String what = array[0] + " " + shown(array[1]);
				compare(differences, what + " made", taken(here, array[0], array[1]), taken(there, array[0], array[1]));
				compare(differences, what + " as it is", taken(here, null, array[1]), taken(there, null, array[1]));
			}
			// What is past every date and the end of a day, and what is before the first
			// year: as each class that has it, and written back from it.
			Object[][] moments = { { "date 'infinity'", Date.class, LocalDate.class },
					{ "date '-infinity'", Date.class, LocalDate.class },
					{ "timestamp '-infinity'", Timestamp.class, LocalDateTime.class },
					{ "timestamptz 'infinity'", Timestamp.class, OffsetDateTime.class },
					{ "time '24:00:00'", Time.class, LocalTime.class },
					{ "date '0044-03-15 BC'", Date.class, LocalDate.class },
					{ "timestamp '0044-03-15 10:00:00 BC'", Timestamp.class, LocalDateTime.class } };
			for (Object[] moment : moments) {
				for (int i = 1; i < moment.length; i++) {
					compare(differences, moment[0] + " as " + moment[i],
							again(here, (String) moment[0], (Class<?>) moment[i]),
							again(there, (String) moment[0], (Class<?>) moment[i]));
				}
			}
			// The escapes of JDBC, once they are asked for.
			String day = "{d '2027-01-02'}";
			String stamp = "{ts '2027-01-02 03:04:05.5'}";
			String[] escapes = { day, "{t '03:04:05'}", stamp, "'a_b' like 'a|_b' {escape '|'}", "'{d}'", "{fn log(1)}",
					"{fn round(1.25, 1)}", "{fn truncate(-1.29, 1)}", "{fn char(65)}", "{fn concat('a', 'b')}",
					"{fn insert('abcdef', 2, 3, 'XY')}", "{fn ucase({fn lcase('Ab')})}", "{fn length(' a ')}",
					"{fn locate('c', 'abcabc')}", "{fn locate('c', 'abcabc', 4)}", "{fn locate('a', 'abc', 2)}",
					"{fn space(2)}", "{fn database()}", "{fn ifnull(null, 'x')}", "{fn user()}", "{fn curdate()}",
					"{fn dayname(" + day + ")}", "{fn monthname(" + day + ")}", "{fn dayofmonth(" + day + ")}",
					"{fn dayofweek(" + day + ")}", "{fn dayofyear(" + day + ")}", "{fn year(" + day + ")}",
					"{fn quarter(" + day + ")}", "{fn month(" + day + ")}", "{fn week(" + day + ")}",
					"{fn hour(" + stamp + ")}", "{fn minute(" + stamp + ")}", "{fn second(" + stamp + ")}",
					"{fn timestampadd(SQL_TSI_QUARTER, 1, " + stamp + ")}",
					"{fn timestampadd(SQL_TSI_HOUR, -4, " + stamp + ")}",
					"{fn timestampdiff(SQL_TSI_HOUR, " + day + ", " + stamp + ")}",
					"{fn timestampdiff(SQL_TSI_HOUR, {d '2026-12-31'}, " + stamp + ")}" };
			String escaped = "select " + String.join(", ", escapes)
					+ " from {oj (values (1)) a(x) left join (values (1)) b(x) on a.x = b.x}";
			mine.setEscapeProcessing(true);
			try (ResultSet a = mine.executeQuery(escaped); ResultSet b = theirs.executeQuery(escaped)) {
				assertThat(a.next() && b.next()).isTrue();
				for (int column = 1; column <= escapes.length; column++) {
					compare(differences, escapes[column - 1], a.getString(column), b.getString(column));
				}
			}
			mine.execute("drop type mood");
		}
		assertThat(differences).containsExactly(
				// The JDBC specification's constant for a boolean; pgjdbc's is BIT.
				"true type: 16 / -7",
				// A type of the server's own is read as its text, where pgjdbc has a
				// class of its own.
				"'{\"a\": 1}'::jsonb class: java.lang.String / org.postgresql.util.PGobject",
				"interval '1 day' class: java.lang.String / org.postgresql.util.PGInterval",
				"''::xml class: java.lang.String / org.postgresql.jdbc.PgSQLXML",
				"'1 2'::int2vector class: java.lang.String / org.postgresql.util.PGobject",
				"'{t,f,NULL}'::bool[] elements' type: 16 bool / -7 bool",
				"array['<a/>'::xml] elements: String[][<a/>] / Object[][<a/>]",
				"'{(1,1),(0,0);(3,3),(2,2)}'::box[] elements: String[][(1,1),(0,0), (3,3),(2,2)] /"
						+ " Object[][(1.0,1.0),(0.0,0.0), (3.0,3.0),(2.0,2.0)]",
				"'{sad,\"so,so\"}'::mood[] elements' type: 1111 mood / 12 mood",
				// setObject's types: a time has no zone, a timestamp's is the server's to
				// tell, as an empty array's is. A timestamp made is the program's
				// instant.
				"time Time[][08:06:59] as it is: {08:06:59} time without time zone[] / {08:06:59+00} time with time zone[]",
				"timestamp Timestamp[][2026-11-22 08:06:00.25] as it is: {\"2026-11-22 08:06:00.25+09:00\"} text /"
						+ " {\"2026-11-22 08:06:00.25+00\"} timestamp with time zone[]",
				"timestamptz Timestamp[][2026-11-22 08:06:00.25] made: {\"2026-11-21 23:06:00.25+00\"} timestamp with"
						+ " time zone[] / {\"2026-11-22 08:06:00.25+00\"} timestamp with time zone[]",
				"timestamptz Timestamp[][2026-11-22 08:06:00.25] as it is: {\"2026-11-22 08:06:00.25+09:00\"} text /"
						+ " {\"2026-11-22 08:06:00.25+00\"} timestamp with time zone[]",
				// A place in the whole string, a name with no blanks behind it, a field
				// and a difference as whole numbers of their unit.
				"{fn locate('c', 'abcabc', 4)}: 6 / 7", "{fn dayname({d '2027-01-02'})}: Saturday / Saturday ",
				"{fn monthname({d '2027-01-02'})}: January / January  ",
				"{fn second({ts '2027-01-02 03:04:05.5'})}: 5 / 5.500000",
				"{fn timestampdiff(SQL_TSI_HOUR, {d '2026-12-31'}, {ts '2027-01-02 03:04:05.5'})}: 51 / 3");
	}

	private static String className(Object value) {
		return value == null ? "null" : value instanceof Array ? "java.sql.Array" : value.getClass().getName();
	}

	// An array's class and elements.
	private static String shown(Object array) {
		if (!(array instanceof Object[] elements)) {
			return array instanceof byte[] octets ? Arrays.toString(octets) : String.valueOf(array);
		}
		List<String> texts = new ArrayList<>();
		for (Object element : elements) {
			texts.add(shown(element));
		}
		return array.getClass().getSimpleName() + texts;
	}

	// An array of a type's elements, or as it is, and its type, as the server read them.
	private static String taken(Connection connection, Object type, Object array) throws SQLException {
		try (PreparedStatement select = connection
			.prepareStatement("select v::text, pg_typeof(v)::text from (select ?) t(v)")) {
			if (type == null) {
				select.setObject(1, array);
			}
			else {
				select.setArray(1, connection.createArrayOf((String) type, (Object[]) array));
			}
			try (ResultSet rows = select.executeQuery()) {
				assertThat(rows.next()).isTrue();
				return rows.getString(1) + " " + rows.getString(2);
			}
		}
	}

	// A moment read as a class, and what the server makes of it again.
	private static String again(Connection connection, String moment, Class<?> as) throws SQLException {
		String type = moment.substring(0, moment.indexOf(' '));
		try (PreparedStatement select = connection.prepareStatement("select " + moment + ", (?::" + type + ")::text")) {
			select.setNull(1, Types.NULL);
			try (ResultSet rows = select.executeQuery()) {
				assertThat(rows.next()).isTrue();
				Object value = rows.getObject(1, as);
				select.setObject(1, value);
				try (ResultSet again = select.executeQuery()) {
					assertThat(again.next()).isTrue();
					return (value instanceof java.util.Date date ? date.getTime() : value) + " " + again.getString(2);
				}
			}
		}
	}

	private static void compare(List<String> differences, String what, Object here, Object there) {
		if (here == null ? there != null : !here.equals(there)) {
			differences.add(what + ": " + here + " / " + there);
		}
	}

	// Statements.

	@Test
	void whatAStatementAnswers() throws Exception {
		try (Connection connection = connect(); Statement statement = connection.createStatement()) {
			// Several commands in one text: each a result, in their order.
			assertThat(statement.execute("create temporary table items (id serial primary key, name text unique);"
					+ " insert into items (name) values ('alpha'), ('beta'); select name from items order by id;"
					+ " update items set name = upper(name)"))
				.isFalse();
			assertThat(statement.getUpdateCount()).isZero();
			assertThat(statement.getMoreResults()).isFalse();
			assertThat(statement.getUpdateCount()).isEqualTo(2);
			assertThat(statement.getMoreResults()).isTrue();
			ResultSet names = statement.getResultSet();
			assertThat(names.next()).isTrue();
			assertThat(names.getString(1)).isEqualTo("alpha");
			assertThat(statement.getMoreResults()).isFalse();
			assertThat(names.isClosed()).isTrue();
			assertThat(statement.getLargeUpdateCount()).isEqualTo(2);
			assertThat(statement.getMoreResults()).isFalse();
			assertThat(statement.getUpdateCount()).isEqualTo(-1);
			assertThat(statement.execute("")).isFalse();
			assertThat(statement.getUpdateCount()).isEqualTo(-1);
			// A count where rows are asked for, and rows where a count is.
			assertThatThrownBy(() -> statement.executeQuery("delete from items where id < 0"))
				.hasFieldOrPropertyWithValue("SQLState", "02000");
			assertThatThrownBy(() -> statement.executeUpdate("select 1")).hasFieldOrPropertyWithValue("SQLState",
					"0100E");

			// The rows written, asked for: every column, the ones named, the ones of a
			// batch.
			assertThat(statement.executeUpdate("insert into items (name) values ('gamma'), ('delta')",
					Statement.RETURN_GENERATED_KEYS))
				.isEqualTo(2);
			try (ResultSet keys = statement.getGeneratedKeys()) {
				assertThat(keys.next()).isTrue();
				assertThat(keys.getInt("id")).isEqualTo(3);
				assertThat(keys.getString("name")).isEqualTo("gamma");
				assertThat(keys.next()).isTrue();
				assertThat(keys.next()).isFalse();
			}
			try (PreparedStatement insert = connection.prepareStatement("insert into items (name) values (?)",
					new String[] { "id" })) {
				insert.setString(1, "epsilon");
				insert.addBatch();
				insert.setString(1, "zeta");
				insert.addBatch();
				assertThat(insert.executeBatch()).containsExactly(1, 1);
				try (ResultSet keys = insert.getGeneratedKeys()) {
					assertThat(keys.getMetaData().getColumnCount()).isEqualTo(1);
					assertThat(keys.next()).isTrue();
					assertThat(keys.getInt(1)).isEqualTo(5);
					assertThat(keys.next()).isTrue();
					assertThat(keys.getInt(1)).isEqualTo(6);
				}
				// A batch the server refuses is undone whole.
				insert.setString(1, "eta");
				insert.addBatch();
				insert.setString(1, "ALPHA");
				insert.addBatch();
				assertThatThrownBy(insert::executeBatch).isInstanceOfSatisfying(BatchUpdateException.class, refused -> {
					assertThat(refused.getUpdateCounts()).containsExactly(Statement.EXECUTE_FAILED,
							Statement.EXECUTE_FAILED);
					assertThat(refused.getSQLState()).isEqualTo("23505");
					assertThat(refused.getCause()).isInstanceOf(SQLIntegrityConstraintViolationException.class);
				});
				assertThat(insert.executeBatch()).isEmpty();
			}
			assertThat(one(connection, "select count(*) from items")).isEqualTo("6");
			statement.addBatch("update items set name = 'one' where id = 1");
			statement.addBatch("update items set name = 'one' where id = 2");
			statement.addBatch("delete from items where id > 4");
			assertThatThrownBy(statement::executeBatch).isInstanceOfSatisfying(BatchUpdateException.class,
					refused -> assertThat(refused.getUpdateCounts()).containsExactly(1, Statement.EXECUTE_FAILED, 2));

			// A prepared statement run twice, described without being run, limited in its
			// rows.
			try (PreparedStatement select = connection
				.prepareStatement("select id, name from items where id > ? order by id")) {
				assertThat(select.getMetaData().getColumnLabel(2)).isEqualTo("name");
				assertThat(select.getParameterMetaData().getParameterCount()).isEqualTo(1);
				assertThat(select.getParameterMetaData().getParameterType(1)).isEqualTo(Types.INTEGER);
				for (int after = 2; after <= 3; after++) {
					select.setInt(1, after);
					try (ResultSet rows = select.executeQuery()) {
						assertThat(rows.next()).isTrue();
						assertThat(rows.getInt(1)).isEqualTo(after + 1);
					}
				}
				select.setMaxRows(1);
				select.setInt(1, 0);
				try (ResultSet rows = select.executeQuery()) {
					assertThat(rows.next()).isTrue();
					assertThat(rows.next()).isFalse();
				}
				assertThatThrownBy(() -> select.executeQuery("select 1")).hasFieldOrPropertyWithValue("SQLState",
						"HY010");
			}
			statement.setMaxRows(2);
			try (ResultSet rows = statement.executeQuery("select id from items order by id")) {
				assertThat(rows.next() && rows.next()).isTrue();
				assertThat(rows.next()).isFalse();
			}
			try (PreparedStatement insert = connection.prepareStatement("delete from items where id = 1")) {
				assertThat(insert.getMetaData()).isNull();
			}

			// The escapes of JDBC are the server's to refuse until they are asked for.
			assertThatThrownBy(() -> statement.executeQuery("select {fn ucase('a')}"))
				.isInstanceOf(SQLSyntaxErrorException.class);
			statement.setEscapeProcessing(true);
			assertThatThrownBy(() -> statement.executeQuery("select {fn ucase('a')")).hasMessageContaining("no end");
			statement.addBatch("insert into items (name) values ({fn ucase('eta')})");
			assertThat(statement.executeBatch()).containsExactly(1);
			try (PreparedStatement select = connection
				.prepareStatement("select {fn timestampdiff(SQL_TSI_MONTH, min(i), max(i))}, {fn concat(?, 'b')}"
						+ " from (values ({d '2026-01-31'}), ({d '2027-03-01'})) t(i) {limit ?}")) {
				select.setEscapeProcessing(true);
				select.setString(1, "a");
				select.setInt(2, 1);
				try (ResultSet rows = select.executeQuery()) {
					assertThat(rows.next()).isTrue();
					assertThat(rows.getInt(1)).isEqualTo(13);
					assertThat(rows.getString(2)).isEqualTo("ab");
				}
			}
			assertThat(connection.nativeSQL("select {fn ucase(?)}, '{'")).isEqualTo("select upper($1), '{'");
		}
	}

	@Test
	void aResultSetIsWalkedBothWays() throws Exception {
		try (Connection connection = connect();
				Statement statement = connection.createStatement(ResultSet.TYPE_SCROLL_INSENSITIVE,
						ResultSet.CONCUR_READ_ONLY);
				ResultSet rows = statement.executeQuery("select generate_series(1, 5)")) {
			assertThat(rows.isBeforeFirst()).isTrue();
			assertThat(rows.last()).isTrue();
			assertThat(rows.getInt(1)).isEqualTo(5);
			assertThat(rows.isLast()).isTrue();
			assertThat(rows.getRow()).isEqualTo(5);
			assertThat(rows.absolute(2)).isTrue();
			assertThat(rows.getInt(1)).isEqualTo(2);
			assertThat(rows.relative(2)).isTrue();
			assertThat(rows.getInt(1)).isEqualTo(4);
			assertThat(rows.absolute(-1)).isTrue();
			assertThat(rows.getInt(1)).isEqualTo(5);
			assertThat(rows.previous()).isTrue();
			assertThat(rows.first()).isTrue();
			assertThat(rows.isFirst()).isTrue();
			assertThat(rows.previous()).isFalse();
			assertThat(rows.isBeforeFirst()).isTrue();
			rows.afterLast();
			assertThat(rows.isAfterLast()).isTrue();
			assertThat(rows.getRow()).isZero();
			try (Statement forward = connection.createStatement(); ResultSet one = forward.executeQuery("select 1")) {
				assertThatThrownBy(one::last).hasFieldOrPropertyWithValue("SQLState", "24000");
				assertThatThrownBy(() -> one.updateInt(1, 2)).isInstanceOf(SQLFeatureNotSupportedException.class);
			}
			assertThatThrownBy(
					() -> connection.createStatement(ResultSet.TYPE_SCROLL_INSENSITIVE, ResultSet.CONCUR_UPDATABLE))
				.isInstanceOf(SQLFeatureNotSupportedException.class);
		}
	}

	// Under a fetch size a transaction's rows come in pieces, as pgjdbc reads them; the
	// server's own list of its portals says how many it holds.
	@Test
	void aFetchSizeReadsTheRowsInPieces() throws Exception {
		List<String> walks = new ArrayList<>();
		for (Driver driver : List.of(new PostgresDriver(), new org.postgresql.Driver())) {
			try (Connection connection = connect(driver, "scramuser", "scrampw")) {
				connection.setAutoCommit(false);
				StringBuilder walk = new StringBuilder();
				for (int count = 0; count < 12; count++) {
					walk.append(walk(connection, count % 2 == 0, count / 2));
				}
				connection.setAutoCommit(true);
				walk.append(walk(connection, true, 5));
				walks.add(walk.toString());
			}
		}
		assertThat(walks.get(0)).isEqualTo(walks.get(1));
		try (Connection connection = connect(); Statement statement = connection.createStatement()) {
			connection.setAutoCommit(false);
			statement.setFetchSize(2);
			String five = "select g from generate_series(1, 5) g; -- one command";
			// What another statement does to the rows to come: nothing, unless it ends
			// the transaction.
			try (ResultSet rows = statement.executeQuery(five)) {
				assertThat(rows.getHoldability()).isEqualTo(ResultSet.CLOSE_CURSORS_AT_COMMIT);
				rows.next();
				assertThat(portals(connection)).isEqualTo("1");
				rows.setFetchSize(0);
				rows.next();
				rows.next();
				assertThat(rows.getRow()).isEqualTo(3);
				assertThat(portals(connection)).isEqualTo("0");
			}
			// Closed early, by the next run or the program's close, a portal is gone.
			statement.executeQuery(five).next();
			statement.setMaxRows(3);
			ResultSet again = statement.executeQuery(five);
			assertThat(portals(connection)).isEqualTo("1");
			int count = 0;
			while (!again.isLast() && again.next()) {
				count++;
			}
			assertThat(count).isEqualTo(3);
			again.close();
			assertThat(portals(connection)).isEqualTo("0");
			statement.setMaxRows(0);
			ResultSet ended = statement.executeQuery(five);
			ended.next();
			connection.commit();
			assertThat(one(connection, "select 1")).isEqualTo("1");
			assertThat(ended.next()).isTrue();
			assertThatThrownBy(ended::next).hasFieldOrPropertyWithValue("SQLState", "34000");
			assertThat(one(connection, "select 1")).isEqualTo("1");
			// A row the server cannot make ends the walk where it is, and a transaction
			// that failed closes its result sets.
			ResultSet failing = statement.executeQuery("select 6 / (4 - g) from generate_series(1, 5) g");
			assertThat(failing.next() && failing.next()).isTrue();
			assertThatThrownBy(failing::next).isInstanceOf(SQLDataException.class);
			assertThatThrownBy(failing::next).hasFieldOrPropertyWithValue("SQLState", "25P02");
			failing.close();
			connection.rollback();
			// A statement of several commands, and one that answers no rows.
			assertThat(statement.execute("select g from generate_series(1, 5) g; select 7")).isTrue();
			assertThat(portals(connection)).isEqualTo("0");
			assertThat(statement.executeUpdate("create temp table written (a int)")).isZero();
			assertThat(statement.executeUpdate("insert into written values (1), (2), (3)")).isEqualTo(3);
			assertThat(one(connection, "select count(*) from written")).isEqualTo("3");
		}
	}

	// What a result set says of itself at each of its rows, and the portals there are.
	private static String walk(Connection connection, boolean prepared, int count) throws SQLException {
		String sql = "select g from generate_series(1, " + count + ") g";
		try (PreparedStatement statement = connection.prepareStatement(sql);
				Statement text = connection.createStatement()) {
			(prepared ? statement : text).setFetchSize(2);
			ResultSet rows = prepared ? statement.executeQuery() : text.executeQuery(sql);
			StringBuilder walk = new StringBuilder(sql + " at most " + rows.getFetchSize() + ":");
			String at = cursor(connection, rows);
			while (rows.next()) {
				walk.append(at).append(" | ").append(rows.getInt(1));
				at = cursor(connection, rows);
			}
			return walk.append(at).append(cursor(connection, rows)).append('\n').toString();
		}
	}

	private static String cursor(Connection connection, ResultSet rows) throws SQLException {
		return " row " + rows.getRow() + (rows.isBeforeFirst() ? " before" : "") + (rows.isFirst() ? " first" : "")
				+ (rows.isLast() ? " last" : "") + (rows.isAfterLast() ? " after" : "") + " portals "
				+ portals(connection);
	}

	// The portals the server holds for the rows of a test's statement.
	private static String portals(Connection connection) throws SQLException {
		return one(connection, "select count(*) from pg_cursors where statement like 'select g from%'");
	}

	// Transactions.

	@Test
	void aTransactionIsTheProgramsToEnd() throws Exception {
		try (Connection connection = connect();
				Connection other = connect();
				Statement statement = connection.createStatement()) {
			statement.execute("create table ledger (id int primary key, amount int)");
			assertThatThrownBy(connection::commit).hasFieldOrPropertyWithValue("SQLState", "25000");
			connection.setAutoCommit(false);
			statement.execute("insert into ledger values (1, 10)");
			assertThat(one(other, "select count(*) from ledger")).isEqualTo("0");
			connection.commit();
			assertThat(one(other, "select count(*) from ledger")).isEqualTo("1");
			statement.execute("insert into ledger values (2, 20)");
			connection.rollback();
			assertThat(one(connection, "select count(*) from ledger")).isEqualTo("1");

			// A savepoint: what came after it is undone, what came before is kept.
			statement.execute("insert into ledger values (3, 30)");
			Savepoint numbered = connection.setSavepoint();
			statement.execute("insert into ledger values (4, 40)");
			Savepoint named = connection.setSavepoint("the \"second\"");
			statement.execute("insert into ledger values (5, 50)");
			connection.rollback(named);
			connection.releaseSavepoint(named);
			assertThat(one(connection, "select count(*) from ledger")).isEqualTo("3");
			connection.rollback(numbered);
			connection.commit();
			assertThat(one(other, "select count(*) from ledger")).isEqualTo("2");
			assertThat(named.getSavepointName()).isEqualTo("the \"second\"");
			assertThat(numbered.getSavepointId()).isEqualTo(1);

			// A transaction that failed refuses every statement, and its commit is a
			// rollback.
			statement.execute("insert into ledger values (6, 60)");
			assertThatThrownBy(() -> statement.execute("insert into ledger values (1, 0)"))
				.isInstanceOf(SQLIntegrityConstraintViolationException.class);
			assertThatThrownBy(() -> statement.execute("select 1")).hasFieldOrPropertyWithValue("SQLState", "25P02");
			assertThatThrownBy(connection::commit).isInstanceOf(SQLException.class)
				.hasFieldOrPropertyWithValue("SQLState", "40000");
			assertThat(one(other, "select count(*) from ledger")).isEqualTo("2");

			// Turning the mode back commits what is open.
			statement.execute("insert into ledger values (7, 70)");
			connection.setAutoCommit(true);
			assertThat(one(other, "select count(*) from ledger")).isEqualTo("3");

			connection.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
			assertThat(connection.getTransactionIsolation()).isEqualTo(Connection.TRANSACTION_SERIALIZABLE);
			connection.setReadOnly(true);
			assertThatThrownBy(() -> statement.execute("delete from ledger")).hasFieldOrPropertyWithValue("SQLState",
					"25006");
			connection.setReadOnly(false);
			connection.setSchema("pg_catalog");
			assertThat(connection.getSchema()).isEqualTo("pg_catalog");
			connection.setSchema(null);
			statement.execute("drop table ledger");
		}
	}

	// Refusals.

	@Test
	void whatTheServerRefusesIsAnExceptionOfItsState() throws Exception {
		try (Connection connection = connect(); Statement statement = connection.createStatement()) {
			assertThatThrownBy(() -> statement.execute("selec 1")).isInstanceOf(SQLSyntaxErrorException.class)
				.hasFieldOrPropertyWithValue("SQLState", "42601")
				.hasMessageContaining("ERROR: syntax error")
				.hasMessageContaining("Position: 1");
			assertThatThrownBy(() -> statement.execute("select 1 / 0")).isInstanceOf(SQLDataException.class)
				.hasFieldOrPropertyWithValue("SQLState", "22012");
			assertThatThrownBy(() -> statement.execute("select * from nowhere"))
				.isInstanceOf(SQLSyntaxErrorException.class)
				.hasFieldOrPropertyWithValue("SQLState", "42P01");
			assertThatThrownBy(() -> statement.execute("do $$ begin raise serialization_failure; end $$"))
				.isInstanceOf(SQLTransactionRollbackException.class);
			assertThatThrownBy(() -> statement.execute("copy (select 1) to stdout"))
				.isInstanceOf(SQLFeatureNotSupportedException.class);
			statement.execute("create temp table copied (a int)");
			for (Statement copying : List.of(statement, connection.prepareStatement("copy copied from stdin"))) {
				assertThatThrownBy(() -> {
					if (copying instanceof PreparedStatement prepared) {
						prepared.execute();
					}
					else {
						copying.execute("copy copied from stdin");
					}
				}).hasFieldOrPropertyWithValue("SQLState", "57014");
				if (copying instanceof PreparedStatement prepared) {
					assertThatThrownBy(() -> {
						prepared.addBatch();
						prepared.executeBatch();
					}).isInstanceOf(SQLFeatureNotSupportedException.class);
				}
			}
			// The connection is as good as before after each.
			assertThat(one(connection, "select 1")).isEqualTo("1");
			// A notice is a warning of the statement that raised it.
			statement.execute("do $$ begin raise notice 'look'; raise warning 'out'; end $$");
			assertThat(statement.getWarnings().getMessage()).contains("look");
			assertThat(statement.getWarnings().getNextWarning().getMessage()).contains("out");
			try (PreparedStatement prepared = connection.prepareStatement("select ?::int")) {
				prepared.setString(1, "x");
				assertThatThrownBy(prepared::executeQuery).isInstanceOf(SQLDataException.class)
					.hasFieldOrPropertyWithValue("SQLState", "22P02");
				prepared.setString(1, "7");
				try (ResultSet rows = prepared.executeQuery()) {
					assertThat(rows.next()).isTrue();
					assertThat(rows.getInt(1)).isEqualTo(7);
				}
			}
			assertThatThrownBy(() -> connection.prepareCall("{call f()}"))
				.isInstanceOf(SQLFeatureNotSupportedException.class)
				.hasMessageContaining("Connection.prepareCall");
			connection.close();
			assertThat(connection.isClosed()).isTrue();
			assertThat(connection.isValid(1)).isFalse();
			assertThatThrownBy(() -> statement.execute("select 1"))
				.isInstanceOf(SQLNonTransientConnectionException.class)
				.hasFieldOrPropertyWithValue("SQLState", "08003");
			assertThatThrownBy(connection::createStatement).hasFieldOrPropertyWithValue("SQLState", "08003");
		}
		// No server where the URL says one is.
		assertThatThrownBy(() -> new PostgresDriver().connect("jdbc:postgresql://127.0.0.1:1/postgres?user=u", null))
			.isInstanceOf(SQLException.class)
			.hasFieldOrPropertyWithValue("SQLState", "08001");
	}

	@Test
	void aStatementOutOfTimeAndOneCancelledEndWithTheServersRefusal() throws Exception {
		try (Connection connection = connect();
				Connection watcher = connect();
				Statement statement = connection.createStatement()) {
			statement.setQueryTimeout(1);
			assertThatThrownBy(() -> statement.execute("select pg_sleep(30)")).isInstanceOf(SQLTimeoutException.class)
				.hasFieldOrPropertyWithValue("SQLState", "57014");
			// The limit is the statement's: another of the connection has none.
			try (Statement unlimited = connection.createStatement()) {
				unlimited.execute("select 1");
				assertThat(one(connection, "show statement_timeout")).isEqualTo("0");
			}
			statement.setQueryTimeout(0);
			// A cancel from another thread, once the server shows the statement running.
			String pid = one(connection, "select pg_backend_pid()");
			CompletableFuture<Throwable> running = CompletableFuture.supplyAsync(() -> {
				try {
					statement.execute("select pg_sleep(30)");
					return null;
				}
				catch (SQLException ex) {
					return ex;
				}
			});
			while (!"active".equals(one(watcher, "select state from pg_stat_activity where pid = " + pid))) {
				assertThat(running).isNotDone();
			}
			statement.cancel();
			assertThat(running.get(30, TimeUnit.SECONDS)).isInstanceOf(SQLException.class)
				.hasFieldOrPropertyWithValue("SQLState", "57014")
				.isNotInstanceOf(SQLTimeoutException.class);
			assertThat(one(connection, "select 1")).isEqualTo("1");
		}
	}

	// What the driver tells of the server and of itself.

	@Test
	void theMetadataBesidePgjdbc() throws Exception {
		try (Connection connection = connect(); Statement statement = connection.createStatement()) {
			DatabaseMetaData database = connection.getMetaData();
			assertThat(database.getDatabaseProductName()).isEqualTo("PostgreSQL");
			assertThat(database.getDatabaseMajorVersion()).isEqualTo(17);
			assertThat(database.getDatabaseProductVersion()).startsWith("17." + database.getDatabaseMinorVersion());
			assertThat(database.getURL()).isEqualTo(url());
			assertThat(database.getUserName()).isEqualTo("scramuser");
			assertThat(database.getDriverName()).isEqualTo("jdbc-postgresql");
			assertThat(database.getJDBCMajorVersion()).isEqualTo(4);
			assertThat(database.supportsTransactions() && database.supportsBatchUpdates()
					&& database.supportsGetGeneratedKeys())
				.isTrue();
			assertThat(database.getConnection()).isSameAs(connection);
			assertThat(connection.getCatalog()).isEqualTo("postgres");
			assertThat(connection.unwrap(Connection.class)).isSameAs(connection);
			assertThat(connection.isWrapperFor(String.class)).isFalse();
			try (ResultSet rows = statement.executeQuery(
					"select 1 as \"One\", 'x'::varchar(7) as two, 1.5::numeric(8,3) as three, now() as four")) {
				ResultSetMetaData described = rows.getMetaData();
				assertThat(described.getColumnCount()).isEqualTo(4);
				assertThat(described.getColumnLabel(1)).isEqualTo("One");
				assertThat(rows.findColumn("one")).isEqualTo(1);
				assertThat(described.getColumnType(2)).isEqualTo(Types.VARCHAR);
				assertThat(described.getPrecision(2)).isEqualTo(7);
				assertThat(described.getPrecision(3)).isEqualTo(8);
				assertThat(described.getScale(3)).isEqualTo(3);
				assertThat(described.getColumnTypeName(4)).isEqualTo("timestamptz");
				assertThat(described.getColumnClassName(4)).isEqualTo("java.sql.Timestamp");
				assertThat(described.isSigned(1)).isTrue();
			}
		}
		// The facts and the catalog's answers beside pgjdbc's, over the same tables: the
		// same but where a line of differences says what each answers.
		try (Connection admin = connect("postgres", "postgres"); Statement statement = admin.createStatement()) {
			statement.execute("create schema meta authorization scramuser; create role clerk");
		}
		try (Connection owner = connect(); Statement statement = owner.createStatement()) {
			statement.execute(
					"""
							create domain meta.positive as numeric(6, 2) check (value > 0);
							create table meta.authors (id serial primary key, name varchar(40) not null unique, born date,
								note text default 'none');
							comment on table meta.authors is 'who wrote';
							comment on column meta.authors.name is 'as printed';
							create table meta.books (id bigint generated always as identity primary key,
								author int references meta.authors on delete cascade, isbn char(13) constraint books_isbn unique,
								price meta.positive, title text not null, tags text[], stamp timestamptz(3), clock time,
								flag boolean, raw bytea, twice int generated always as (author * 2) stored);
							create index books_price on meta.books (price desc nulls last) where price > 1;
							create index books_title on meta.books (lower(title));
							create table meta.shelves (author int, book bigint, primary key (book, author),
								foreign key (book) references meta.books on update restrict,
								foreign key (author) references meta.authors deferrable initially deferred);
							create view meta.cheap as select title, price from meta.books where price < 10;
							create sequence meta.counter;
							create type meta.mood as enum ('sad', 'ok');
							create type meta.pair as (a int, b meta.mood);
							comment on type meta.pair is 'two';
							create table meta.reprints (printed date) inherits (meta.authors);
							grant select on meta.books to public;
							grant update (price) on meta.books to clerk with grant option;
							create function meta.twice(n int default 1) returns int language sql as 'select n * 2';
							comment on function meta.twice(int) is 'twice as much';
							create function meta.both(meta.mood, out n int, out m meta.pair) language sql as 'select 1, null::meta.pair';
							create function meta.pairs(n int) returns setof meta.pair language sql as 'select n, null::meta.mood';
							create function meta.nothing() returns void language sql as '';
							create procedure meta.fill(n meta.positive, inout done text[]) language sql as 'select done';
							""");
		}
		List<String> differences = new ArrayList<>();
		try (Connection here = connect();
				Connection there = connect(new org.postgresql.Driver(), "scramuser", "scrampw")) {
			DatabaseMetaData mine = here.getMetaData();
			DatabaseMetaData theirs = there.getMetaData();
			// Every fact asked without an argument, and with each constant it takes.
			for (java.lang.reflect.Method method : DatabaseMetaData.class.getMethods()) {
				Class<?> answer = method.getReturnType();
				if (answer != boolean.class && answer != int.class && answer != String.class) {
					continue;
				}
				List<Object[]> arguments = new ArrayList<>();
				if (method.getParameterCount() == 0) {
					arguments.add(new Object[0]);
				}
				else if (method.getParameterCount() == 1 && method.getParameterTypes()[0] == int.class) {
					int[] constants = method.getName().contains("Holdability")
							? new int[] { ResultSet.HOLD_CURSORS_OVER_COMMIT, ResultSet.CLOSE_CURSORS_AT_COMMIT }
							: method.getName().contains("Isolation")
									? new int[] { Connection.TRANSACTION_READ_UNCOMMITTED,
											Connection.TRANSACTION_SERIALIZABLE }
									: new int[] { ResultSet.TYPE_FORWARD_ONLY, ResultSet.TYPE_SCROLL_INSENSITIVE };
					for (int constant : constants) {
						arguments.add(new Object[] { constant });
					}
				}
				for (Object[] given : arguments) {
					String what = method.getName() + (given.length == 0 ? "" : "(" + given[0] + ")");
					Object ours = ask(method, mine, given);
					Object other = ask(method, theirs, given);
					if (what.equals("getSQLKeywords")) {
						List<String> missing = new ArrayList<>(List.of(other.toString().split(",")));
						missing.removeAll(List.of(ours.toString().split(",")));
						differences.add("getSQLKeywords lacks " + missing);
					}
					else {
						compare(differences, what, ours, other);
					}
				}
			}
			compareRows(differences, "getCatalogs", metadata -> metadata.getCatalogs(), mine, theirs);
			compareRows(differences, "getSchemas", metadata -> metadata.getSchemas(), mine, theirs);
			compareRows(differences, "getSchemas meta", metadata -> metadata.getSchemas(null, "m_t%"), mine, theirs);
			compareRows(differences, "getTableTypes", metadata -> metadata.getTableTypes(), mine, theirs);
			compareRows(differences, "getTables", metadata -> metadata.getTables(null, "meta", "%", null), mine,
					theirs);
			compareRows(differences, "getTables TABLE",
					metadata -> metadata.getTables(null, "met_", "b%", new String[] { "TABLE" }), mine, theirs);
			compareRows(differences, "getColumns", metadata -> metadata.getColumns(null, "meta", "%", "%"), mine,
					theirs);
			// A column's position counts the columns its pattern leaves out.
			compareRows(differences, "getColumns t%", metadata -> metadata.getColumns(null, "meta", "books", "t%"),
					mine, theirs);
			// A catalog is the session's database.
			try (ResultSet none = mine.getTables("template1", "meta", "%", null)) {
				assertThat(none.next()).isFalse();
			}
			compareRows(differences, "getPrimaryKeys", metadata -> metadata.getPrimaryKeys(null, "meta", "shelves"),
					mine, theirs);
			compareRows(differences, "getImportedKeys", metadata -> metadata.getImportedKeys(null, "meta", "shelves"),
					mine, theirs);
			compareRows(differences, "getExportedKeys", metadata -> metadata.getExportedKeys(null, "meta", "authors"),
					mine, theirs);
			compareRows(differences, "getCrossReference",
					metadata -> metadata.getCrossReference(null, "meta", "books", null, "meta", "shelves"), mine,
					theirs);
			compareRows(differences, "getIndexInfo",
					metadata -> metadata.getIndexInfo(null, "meta", "books", false, false), mine, theirs);
			compareRows(differences, "getIndexInfo unique",
					metadata -> metadata.getIndexInfo(null, "meta", "authors", true, true), mine, theirs);
			compareRows(differences, "getClientInfoProperties", metadata -> metadata.getClientInfoProperties(), mine,
					theirs);
			compareRows(differences, "getProcedures", metadata -> metadata.getProcedures(null, "meta", null), mine,
					theirs);
			compareRows(differences, "getProcedureColumns",
					metadata -> metadata.getProcedureColumns(null, "meta", "fill", "%"), mine, theirs);
			compareRows(differences, "getFunctions", metadata -> metadata.getFunctions(null, "meta", "%"), mine,
					theirs);
			for (String function : new String[] { "twice", "both", "pairs", "nothing" }) {
				compareRows(differences, "getFunctionColumns " + function,
						metadata -> metadata.getFunctionColumns(null, "meta", function, null), mine, theirs);
			}
			compareRows(differences, "getBestRowIdentifier", metadata -> metadata.getBestRowIdentifier(null, "meta",
					"shelves", DatabaseMetaData.bestRowSession, false), mine, theirs);
			compareRows(differences, "getVersionColumns", metadata -> metadata.getVersionColumns(null, "meta", "books"),
					mine, theirs);
			compareRows(differences, "getUDTs", metadata -> metadata.getUDTs(null, "meta", null, null), mine, theirs);
			compareRows(differences, "getUDTs by name",
					metadata -> metadata.getUDTs(null, "public", "meta.p%", new int[] { Types.DISTINCT }), mine,
					theirs);
			// pgjdbc knows no MAINTAIN, gives a column the privileges of its table alone
			// or
			// its own alone, those a column cannot have among them, and refuses the four
			// after the privileges.
			assertThat(lines(mine.getTablePrivileges(null, "meta", "books"))).containsExactly(
					"TABLE_CAT TABLE_SCHEM TABLE_NAME GRANTOR GRANTEE PRIVILEGE IS_GRANTABLE",
					"postgres meta books scramuser scramuser DELETE YES",
					"postgres meta books scramuser scramuser INSERT YES",
					"postgres meta books scramuser scramuser MAINTAIN YES",
					"postgres meta books scramuser scramuser REFERENCES YES",
					"postgres meta books scramuser PUBLIC SELECT NO",
					"postgres meta books scramuser scramuser SELECT YES",
					"postgres meta books scramuser scramuser TRIGGER YES",
					"postgres meta books scramuser scramuser TRUNCATE YES",
					"postgres meta books scramuser scramuser UPDATE YES");
			assertThat(lines(mine.getColumnPrivileges(null, "meta", "books", "pr%"))).containsExactly(
					"TABLE_CAT TABLE_SCHEM TABLE_NAME COLUMN_NAME GRANTOR GRANTEE PRIVILEGE IS_GRANTABLE",
					"postgres meta books price scramuser scramuser INSERT YES",
					"postgres meta books price scramuser scramuser REFERENCES YES",
					"postgres meta books price scramuser PUBLIC SELECT NO",
					"postgres meta books price scramuser scramuser SELECT YES",
					"postgres meta books price scramuser clerk UPDATE YES",
					"postgres meta books price scramuser scramuser UPDATE YES");
			assertThat(lines(mine.getSuperTypes(null, null, null)))
				.containsExactly("TYPE_CAT TYPE_SCHEM TYPE_NAME SUPERTYPE_CAT SUPERTYPE_SCHEM SUPERTYPE_NAME");
			assertThat(lines(mine.getSuperTables(null, "meta", null)))
				.containsExactly("TABLE_CAT TABLE_SCHEM TABLE_NAME SUPERTABLE_NAME", "postgres meta reprints authors");
			assertThat(lines(mine.getAttributes(null, "meta", "pair", null))).containsExactly(
					"TYPE_CAT TYPE_SCHEM TYPE_NAME ATTR_NAME DATA_TYPE ATTR_TYPE_NAME ATTR_SIZE DECIMAL_DIGITS"
							+ " NUM_PREC_RADIX NULLABLE REMARKS ATTR_DEF SQL_DATA_TYPE SQL_DATETIME_SUB CHAR_OCTET_LENGTH"
							+ " ORDINAL_POSITION IS_NULLABLE SCOPE_CATALOG SCOPE_SCHEMA SCOPE_TABLE SOURCE_DATA_TYPE",
					"postgres meta pair a 4 int4 10 0 10 1 null null null null null 1 YES null null null null",
					"postgres meta pair b 1111 \"meta\".\"mood\" 2147483647 null 10 1 null null null null null 2 YES null"
							+ " null null null");
			assertThat(lines(mine.getPseudoColumns(null, "meta", "books", "%min"))).containsExactly(
					"TABLE_CAT TABLE_SCHEM TABLE_NAME COLUMN_NAME DATA_TYPE COLUMN_SIZE DECIMAL_DIGITS NUM_PREC_RADIX"
							+ " COLUMN_USAGE REMARKS CHAR_OCTET_LENGTH IS_NULLABLE",
					"postgres meta books cmin 1111 null null 10 NO_USAGE_RESTRICTIONS null null NO",
					"postgres meta books xmin 1111 null null 10 NO_USAGE_RESTRICTIONS null null NO");
			// pgjdbc lists the pseudo-types and each domain and composite type too, and
			// no
			// precision but of a type a declaration gives one.
			List<String> types = lines(mine.getTypeInfo());
			assertThat(types.get(0))
				.isEqualTo("TYPE_NAME DATA_TYPE PRECISION LITERAL_PREFIX LITERAL_SUFFIX CREATE_PARAMS"
						+ " NULLABLE CASE_SENSITIVE SEARCHABLE UNSIGNED_ATTRIBUTE FIXED_PREC_SCALE AUTO_INCREMENT"
						+ " LOCAL_TYPE_NAME MINIMUM_SCALE MAXIMUM_SCALE SQL_DATA_TYPE SQL_DATETIME_SUB NUM_PREC_RADIX");
			assertThat(types).containsSubsequence("int8 -5 19 null null null 1 f 3 f f f null 0 0 null null 10",
					"bigserial -5 19 null null null 1 f 3 f f t null 0 0 null null 10",
					"oid -5 10 null null null 1 f 3 t f f null 0 0 null null 10",
					"bpchar 1 10485760 ' ' null 1 t 3 t f f null 0 0 null null 10",
					"numeric 2 1000 null null null 1 f 3 f f f null 0 1000 null null 10",
					"varchar 12 10485760 ' ' null 1 t 3 t f f null 0 0 null null 10",
					"timestamptz 93 32 ' ' null 1 f 3 t f f null 0 6 null null 10",
					"\"meta\".\"mood\" 1111 null ' ' null 1 f 3 t f f null 0 0 null null 10",
					"money 1111 null ' ' null 1 f 3 t t f null 0 0 null null 10",
					"DISTINCT 2001 null ' ' null 1 f 3 t f f null 0 0 null null 10",
					"STRUCT 2002 null ' ' null 1 f 3 t f f null 0 0 null null 10",
					"_int4 2003 null ' ' null 1 f 3 t f f null 0 0 null null 10");
			// What a result's columns are of.
			String sql = "select b.*, a.name, 1 as one, null::meta.mood as mood"
					+ " from meta.books b join meta.authors a on a.id = b.author";
			try (Statement a = here.createStatement();
					Statement b = there.createStatement();
					ResultSet ours = a.executeQuery(sql);
					ResultSet other = b.executeQuery(sql)) {
				ResultSetMetaData described = ours.getMetaData();
				ResultSetMetaData theirDescription = other.getMetaData();
				for (int column = 1; column <= described.getColumnCount(); column++) {
					String what = described.getColumnLabel(column);
					compare(differences, what + " table", described.getTableName(column),
							theirDescription.getTableName(column));
					compare(differences, what + " schema", described.getSchemaName(column),
							theirDescription.getSchemaName(column));
					compare(differences, what + " catalog", described.getCatalogName(column),
							theirDescription.getCatalogName(column));
					compare(differences, what + " nullable", described.isNullable(column),
							theirDescription.isNullable(column));
					compare(differences, what + " auto-increment", described.isAutoIncrement(column),
							theirDescription.isAutoIncrement(column));
					compare(differences, what + " type name", described.getColumnTypeName(column),
							theirDescription.getColumnTypeName(column));
				}
			}
		}
		// (The order of getMethods is not fixed.)
		assertThat(differences).containsExactlyInAnyOrder(
				// The driver's own name and version, and the version of JDBC it is
				// written
				// against.
				"getDriverName: jdbc-postgresql / PostgreSQL JDBC Driver", "getDriverVersion: 0.1 / 42.7.14",
				"getDriverMajorVersion: 0 / 42", "getDriverMinorVersion: 1 / 7", "getJDBCMinorVersion: 3 / 2",
				// The catalog lists tables and functions out of the user's reach.
				"allProceduresAreCallable: false / true", "allTablesAreSelectable: false / true",
				// Key words of SQL/XML and some others are SQL:2003's in the
				// documentation's
				// table.
				"getSQLKeywords lacks [connection, content, document, generated, mapping, restrict, server, standalone,"
						+ " strip, version, whitespace, wrapper, xml, xmlattributes, xmlconcat, xmlelement, xmlforest,"
						+ " xmlnamespaces, xmlparse, xmlpi, xmlroot, xmlserialize]",
				// Every function of {fn ..} the server has; no {call ..}.
				"getNumericFunctions: " + Escapes.NUMERIC
						+ " / abs,acos,asin,atan,atan2,ceiling,cos,cot,degrees,exp,floor,log,log10,mod,pi,"
						+ "power,radians,round,sign,sin,sqrt,tan,truncate",
				"getStringFunctions: " + Escapes.STRING
						+ " / ascii,char,concat,lcase,left,length,ltrim,repeat,rtrim,space,substring,ucase,"
						+ "replace",
				"getTimeDateFunctions: " + Escapes.TIME_DATE
						+ " / curdate,curtime,dayname,dayofmonth,dayofweek,dayofyear,hour,minute,month,"
						+ "monthname,now,quarter,second,week,year,timestampadd",
				"supportsStoredProcedures: false / true", "supportsStoredFunctionsUsingCallSyntax: false / true",
				// A name not quoted may hold a dollar sign; the server has procedures.
				"getExtraNameCharacters: $ / ", "getProcedureTerm: procedure / function",
				// A result set updates no row, and holds no ref cursor or large object.
				"ownUpdatesAreVisible(1003): false / true", "ownUpdatesAreVisible(1004): false / true",
				"ownDeletesAreVisible(1003): false / true", "ownDeletesAreVisible(1004): false / true",
				"ownInsertsAreVisible(1003): false / true", "ownInsertsAreVisible(1004): false / true",
				"supportsMultipleOpenResults: true / false", "supportsResultSetHoldability(2): false / true",
				"locatorsUpdateCopy: false / true", "supportsRefCursors: false / true",
				// The documentation's limits, and the server's max_connections.
				"getMaxColumnsInSelect: 1664 / 0", "getMaxConnections: 100 / 8192", "getMaxRowSize: 0 / 1073741824",
				// pg_toast is a schema.
				"getSchemas rows: 5 / 4", "getSchemas TABLE_SCHEM: pg_toast / public",
				// What JDBC says may be null is.
				"getTables TYPE_CAT: null / ", "getTables TYPE_SCHEM: null / ", "getTables TYPE_NAME: null / ",
				"getTables SELF_REFERENCING_COL_NAME: null / ", "getTables REF_GENERATION: null / ",
				"getTables TABLE TYPE_CAT: null / ", "getTables TABLE TYPE_SCHEM: null / ",
				"getTables TABLE TYPE_NAME: null / ", "getTables TABLE SELF_REFERENCING_COL_NAME: null / ",
				"getTables TABLE REF_GENERATION: null / ",
				// A column's type is what a result set of it tells (a boolean BOOLEAN,
				// serial int4, a date of ten characters); no digits where none apply.
				"getColumns DATA_TYPE: 16 / -7", "getColumns TYPE_NAME: int4 / serial",
				"getColumns COLUMN_SIZE: 10 / 13", "getColumns DECIMAL_DIGITS: null / 0",
				"getColumns t% DECIMAL_DIGITS: null / 0",
				// Ordered by the column's name, as JDBC says.
				"getPrimaryKeys COLUMN_NAME: author / book, book / author", "getPrimaryKeys KEY_SEQ: 2 / 1, 1 / 2",
				// JDBC's thirteen columns.
				"getIndexInfo labels: [TABLE_CAT, TABLE_SCHEM, TABLE_NAME, NON_UNIQUE, INDEX_QUALIFIER, INDEX_NAME, TYPE,"
						+ " ORDINAL_POSITION, COLUMN_NAME, ASC_OR_DESC, CARDINALITY, PAGES, FILTER_CONDITION] / [TABLE_CAT,"
						+ " TABLE_SCHEM, TABLE_NAME, NON_UNIQUE, INDEX_QUALIFIER, INDEX_NAME, TYPE, ORDINAL_POSITION,"
						+ " COLUMN_NAME, ASC_OR_DESC, CARDINALITY, PAGES, FILTER_CONDITION, REMARKS]",
				"getIndexInfo REMARKS: (none) / null",
				"getIndexInfo unique labels: [TABLE_CAT, TABLE_SCHEM, TABLE_NAME, NON_UNIQUE, INDEX_QUALIFIER, INDEX_NAME,"
						+ " TYPE, ORDINAL_POSITION, COLUMN_NAME, ASC_OR_DESC, CARDINALITY, PAGES, FILTER_CONDITION] /"
						+ " [TABLE_CAT, TABLE_SCHEM, TABLE_NAME, NON_UNIQUE, INDEX_QUALIFIER, INDEX_NAME, TYPE,"
						+ " ORDINAL_POSITION, COLUMN_NAME, ASC_OR_DESC, CARDINALITY, PAGES, FILTER_CONDITION, REMARKS]",
				"getIndexInfo unique REMARKS: (none) / null",
				"getClientInfoProperties DESCRIPTION: The name the server shows for the session / The name of the"
						+ " application currently utilizing the connection.",
				// A procedure returns no value, and neither does a void function. An enum
				// is
				// OTHER, as in a result; a parameter without a name is called by its
				// number;
				// the columns of a table a function returns are counted from 1.
				"getProcedures PROCEDURE_TYPE: 1 / 2", "getFunctionColumns both COLUMN_NAME: $1 / ",
				"getFunctionColumns both DATA_TYPE: 1111 / 12", "getFunctionColumns pairs DATA_TYPE: 1111 / 12",
				"getFunctionColumns pairs ORDINAL_POSITION: 1 / 0, 2 / 0", "getFunctionColumns nothing rows: 0 / 1",
				"getVersionColumns BUFFER_LENGTH: 6 / null",
				// A result's column of a table tells its schema; its type is int8, not
				// serial.
				"id schema: meta / ", "id type name: int8 / bigserial", "author schema: meta / ",
				"isbn schema: meta / ", "price schema: meta / ", "title schema: meta / ", "tags schema: meta / ",
				"stamp schema: meta / ", "clock schema: meta / ", "flag schema: meta / ", "raw schema: meta / ",
				"twice schema: meta / ", "name schema: meta / ");
	}

	private static Object ask(java.lang.reflect.Method method, DatabaseMetaData metadata, Object[] arguments) {
		try {
			return method.invoke(metadata, arguments);
		}
		catch (ReflectiveOperationException ex) {
			return "refused: " + ex.getCause();
		}
	}

	// The rows of two answers of the catalog, a difference a line: the labels, then each
	// row's values by label.
	private interface Catalog {

		ResultSet ask(DatabaseMetaData metadata) throws SQLException;

	}

	private static void compareRows(List<String> differences, String what, Catalog question, DatabaseMetaData here,
			DatabaseMetaData there) throws SQLException {
		List<List<String>> mine;
		try {
			mine = rows(question.ask(here));
		}
		catch (SQLException ex) {
			differences.add(what + ": refused " + ex);
			return;
		}
		List<List<String>> theirs = rows(question.ask(there));
		compare(differences, what + " labels", mine.get(0), theirs.get(0));
		compare(differences, what + " rows", mine.size() - 1, theirs.size() - 1);
		// A column's differences in one line: each pair of answers that differ, once.
		for (int column = 0; column < theirs.get(0).size(); column++) {
			int at = mine.get(0).indexOf(theirs.get(0).get(column));
			java.util.Set<String> pairs = new java.util.LinkedHashSet<>();
			for (int row = 1; row < Math.min(mine.size(), theirs.size()); row++) {
				String ours = at < 0 ? "(none)" : mine.get(row).get(at);
				String other = theirs.get(row).get(column);
				if (ours == null ? other != null : !ours.equals(other)) {
					pairs.add(ours + " / " + other);
				}
			}
			if (!pairs.isEmpty()) {
				differences.add(what + " " + theirs.get(0).get(column) + ": " + String.join(", ", pairs));
			}
		}
	}

	// The labels and the rows of an answer, a line each.
	private static List<String> lines(ResultSet answer) throws SQLException {
		return rows(answer).stream().map(row -> String.join(" ", row)).toList();
	}

	private static List<List<String>> rows(ResultSet rows) throws SQLException {
		try (rows) {
			List<List<String>> lines = new ArrayList<>();
			ResultSetMetaData described = rows.getMetaData();
			List<String> labels = new ArrayList<>();
			for (int column = 1; column <= described.getColumnCount(); column++) {
				labels.add(described.getColumnLabel(column));
			}
			lines.add(labels);
			while (rows.next()) {
				List<String> line = new ArrayList<>();
				for (int column = 1; column <= labels.size(); column++) {
					line.add(rows.getString(column));
				}
				lines.add(line);
			}
			return lines;
		}
	}

}
