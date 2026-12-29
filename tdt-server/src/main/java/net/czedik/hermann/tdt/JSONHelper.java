package net.czedik.hermann.tdt;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

public class JSONHelper {
    // Numbers and booleans missing from a message or an old state file mean 0 and false, not an error
    public static final ObjectMapper objectMapper = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();

    private JSONHelper() {
        // hide constructor
    }

    public static String objectToJsonString(Object object) {
        try {
            return objectMapper.writeValueAsString(object);
        } catch (JacksonException e) {
            // error handling of the lazy programmer
            throw new IllegalArgumentException(e);
        }
    }

    public static JsonNode stringToJsonNode(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (JacksonException e) {
            // error handling of the lazy programmer
            throw new IllegalArgumentException(e);
        }
    }
}
