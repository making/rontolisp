package am.ik.rontolisp.wasi.config;

import java.util.List;
import java.util.Optional;

import am.ik.rontolisp.wit.WitException;
import am.ik.rontolisp.wit.WitImport;

/**
 * The program's settings, {@code wasi:config/store}: values by name, such as a database's
 * address or a password, which the host holds for the program rather than its source.
 *
 * <pre>
 * Config config = ServiceLoader.load(Config.class).findFirst().orElseThrow();
 * String url = config.get("DATABASE_URL").orElseThrow();
 * </pre>
 *
 * <p>
 * Under a JDK and on rontolisp's interpreter and JVM the provider is
 * {@link EnvironmentConfig}, the process's environment variables. In a component
 * rontolisp compiles it is the host's ({@code wasmtime run -S config -S config-var=..});
 * in a {@code --no-wasi} module the generated glue's, a Cloudflare Worker's variables and
 * secrets.
 */
@WitImport(value = "wasi:config/store", wit = "wit/config.wit")
public interface Config {

	/**
	 * A setting's value.
	 * @param key its name
	 * @return its value, empty where the host has no such setting
	 * @throws WitException carrying an {@link Error} where the host could not answer
	 */
	Optional<String> get(String key);

	/**
	 * Every setting.
	 * @return the host's settings, in the host's order
	 * @throws WitException carrying an {@link Error} where the host could not answer
	 */
	List<Setting> getAll();

	/**
	 * A setting of {@link #getAll()}.
	 *
	 * @param key its name
	 * @param value its value
	 */
	record Setting(String key, String value) {
	}

	/**
	 * Why the host could not answer: the source of its settings failed, or reading it.
	 */
	sealed interface Error {

		/**
		 * The source of the settings failed.
		 *
		 * @param value what it said
		 */
		record Upstream(String value) implements Error {
		}

		/**
		 * Reading the settings failed.
		 *
		 * @param value what failed
		 */
		record Io(String value) implements Error {
		}

	}

}
