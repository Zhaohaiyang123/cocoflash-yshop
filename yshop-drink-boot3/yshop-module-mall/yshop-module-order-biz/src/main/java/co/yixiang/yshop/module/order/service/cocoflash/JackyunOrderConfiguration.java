package co.yixiang.yshop.module.order.service.cocoflash;

import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunSaleClient;
import co.yixiang.yshop.module.order.service.cocoflash.jackyun.ChannelIdentity;
import co.yixiang.yshop.module.order.service.cocoflash.jackyun.JackyunTradeService;
import co.yixiang.yshop.module.product.service.cocoflash.jackyun.JackyunGateway;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import javax.sql.DataSource;

@Configuration(proxyBeanMethods = false)
@Profile("jackyun-test-store & cocoflash-order-mock & cocoflash-jackyun-test")
@ConditionalOnExpression("'${cocoflash.catalog.enabled:false}' == 'true' && '${cocoflash.catalog.source:}' == 'jackyun-test-store' && '${cocoflash.order.mock.enabled:false}' == 'true' && '${cocoflash.order.jackyun-test.enabled:false}' == 'true' && '${cocoflash.order.jackyun-test.isolation-marker:}' == 'CF-ISOLATED-0002' && '${cocoflash.jackyun.writes-enabled:false}' == 'true'")
class JackyunOrderConfiguration {
    @Bean @ConditionalOnMissingBean(JackyunTradeService.Transport.class)
    JackyunTradeService.Transport jackyunTradeTransport(JackyunGateway gateway) {
        return new JackyunTradeService.Transport() {
            public com.fasterxml.jackson.databind.JsonNode call(String method, com.fasterxml.jackson.databind.node.ObjectNode body) throws java.io.IOException { return gateway.call(method,body); }
            public com.fasterxml.jackson.databind.JsonNode authorizedCall(String method, com.fasterxml.jackson.databind.node.ObjectNode body,String source,String trade) throws java.io.IOException { return gateway.authorizedCall(method,body,source,trade); }
        };
    }
    @Bean JackyunSaleFlow jackyunSaleFlow(DataSource db, PurchaseOrderStore orders, ObjectMapper json, JackyunTradeService.Transport transport) {
        return new JackyunSaleFlow(db,orders,json,transport,new JackyunSaleClient.Statuses(1010,1050,4112,5010,1),"worker",
                new ChannelIdentity(System.getenv("COCOFLASH_TEST_CRM_REFERENCE"),System.getenv("COCOFLASH_TEST_CRM_NAME"),System.getenv("COCOFLASH_TEST_CRM_RECOVERY_SOURCE"),System.getenv("COCOFLASH_TEST_SALE_METHOD")));
    }
}
