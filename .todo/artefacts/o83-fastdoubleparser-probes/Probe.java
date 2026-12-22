import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Map;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

public class Probe {
    static void run(String label, java.util.function.Supplier<Object> s) {
        try {
            System.out.println(label + ": " + s.get());
        } catch (Throwable t) {
            System.out.println(label + ": " + t);
        }
    }

    public static void main(String[] args) {
        JsonMapper mapper = JsonMapper.builder().build();
        JsonMapper big = JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
        run("double", () -> mapper.readValue("{\"k\":2.5,\"n\":-0.0,\"e\":1e300}", Map.class));
        run("float", () -> mapper.readValue("1.25", float.class));
        run("bigint", () -> mapper.readValue("123456789012345678901234567890", Object.class));
        run("bigdec", () -> mapper.readValue("3.14159265358979323846", BigDecimal.class));
        run("bigdec map", () -> big.readValue("{\"k\":2.50}", Map.class));
        run("bigint typed", () -> mapper.readValue("98765432109876543210", BigInteger.class));
        run("double from bytes", () -> mapper.readValue("[0.1,1e-7]".getBytes(), Object.class));
    }
}
