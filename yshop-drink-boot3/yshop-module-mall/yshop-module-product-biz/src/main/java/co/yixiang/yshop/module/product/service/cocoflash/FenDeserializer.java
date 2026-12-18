package co.yixiang.yshop.module.product.service.cocoflash;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import java.io.IOException;

/** Accept only integer fen; never round client input. */
public class FenDeserializer extends StdDeserializer<Integer> {
    public FenDeserializer() { super(Integer.class); }
    @Override public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) throw JsonMappingException.from(parser, "价格必须是整数分");
        return parser.getIntValue();
    }
}
