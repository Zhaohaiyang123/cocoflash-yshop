package co.yixiang.yshop.module.order.service.cocoflash;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;

import java.io.IOException;

/** Accept integer identifiers without rounding fractional JSON numbers. */
public class CheckoutIdDeserializer extends StdDeserializer<Long> {
    public CheckoutIdDeserializer() { super(Long.class); }

    @Override
    public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) throw JsonMappingException.from(parser, "编号必须是整数");
        return parser.getLongValue();
    }
}
