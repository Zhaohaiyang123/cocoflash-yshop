package co.yixiang.yshop.module.product.service.cocoflash;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** Require textual labels rather than allowing Jackson to coerce numbers. */
public class StrictDisplayValuesDeserializer extends JsonDeserializer<Map<String, String>> {
    @Override
    public Map<String, String> deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        JsonNode node = parser.getCodec().readTree(parser);
        if (node == null || !node.isObject()) throw JsonMappingException.from(parser, "规格值必须是对象");
        Map<String, String> result = new LinkedHashMap<>();
        var fields = node.fields();
        while (fields.hasNext()) {
            var field = fields.next();
            if (!field.getValue().isTextual()) throw JsonMappingException.from(parser, "规格值必须是文字");
            result.put(field.getKey(), field.getValue().textValue());
        }
        return result;
    }
}
