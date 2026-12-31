package am.ik.rontolisp.testsupport;

import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class YamlResourcesTest {

	/**
	 * The shared reader takes a document past snakeyaml-engine's default 3,145,728 code
	 * point limit, which {@code java-spec.yaml} sat some 10,000 code points below
	 * (measured 2026-12-31).
	 */
	@Test
	void theSpecReaderTakesADocumentPastSnakeyamlsDefaultCodePointLimit() throws Exception {
		int length = 3_200_000;
		String document = "note: \"" + "x".repeat(length) + "\"\n";
		Map<?, ?> parsed = YamlResources.mapper().readValue(YamlResources.safeReader(document), Map.class);
		assertThat(((String) java.util.Objects.requireNonNull(parsed.get("note"))).length()).isEqualTo(length);
	}

}
