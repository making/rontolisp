package am.ik.rontolisp.wasi.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * {@link Config} over the process's environment variables: the provider
 * {@code ServiceLoader} finds under a JDK and on rontolisp's interpreter and JVM, listed
 * in {@code META-INF/services}. A WebAssembly module or component rontolisp compiles
 * never consults it; there the host answers.
 */
public class EnvironmentConfig implements Config {

	/** The provider, made by {@code ServiceLoader}. */
	public EnvironmentConfig() {
	}

	@Override
	public Optional<String> get(String key) {
		return Optional.ofNullable(System.getenv(key));
	}

	/**
	 * Every environment variable, by name.
	 * @return the variables, sorted by name: the environment has no order of its own
	 */
	@Override
	public List<Setting> getAll() {
		List<Setting> all = new ArrayList<>();
		for (Map.Entry<String, String> variable : System.getenv().entrySet()) {
			all.add(new Setting(variable.getKey(), variable.getValue()));
		}
		all.sort((a, b) -> a.key().compareTo(b.key()));
		return all;
	}

}
