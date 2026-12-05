package in.rks.academy.online;

import static org.assertj.core.api.Assertions.assertThat;

import in.rks.academy.config.AppProperties;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class HttpCashfreeGatewayTest {

    static HttpCashfreeGateway gateway(String appId, String secret) {
        AppProperties props = new AppProperties(null, "http://localhost:3000", null, null, null, null, null,
                new AppProperties.Payments(new AppProperties.Payments.Cashfree("sandbox", appId, secret, "2023-08-01")));
        return new HttpCashfreeGateway(props, RestClient.builder());
    }

    static String hmac(String secret, String payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return Base64.getEncoder().encodeToString(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void acceptsOnlyCashfreesSignatureOverTimestampAndBody() throws Exception {
        HttpCashfreeGateway g = gateway("app", "secret-key");
        String body = "{\"data\":{\"order\":{\"order_id\":\"rks_1\"}}}";
        String good = hmac("secret-key", "1700000000000" + body);
        assertThat(g.verifyWebhook(body, "1700000000000", good)).isTrue();
        assertThat(g.verifyWebhook(body + " ", "1700000000000", good)).as("body changed").isFalse();
        assertThat(g.verifyWebhook(body, "1700000000001", good)).as("timestamp changed").isFalse();
        assertThat(g.verifyWebhook(body, "1700000000000", hmac("other-key", "1700000000000" + body))).isFalse();
        assertThat(g.verifyWebhook(body, null, good)).isFalse();
    }

    @Test
    void isOffUntilBothKeysAreSet() {
        assertThat(gateway("", "").enabled()).isFalse();
        assertThat(gateway("app", null).enabled()).isFalse();
        assertThat(gateway("app", "secret").enabled()).isTrue();
        assertThat(gateway("", "").verifyWebhook("{}", "1", "x")).isFalse();
    }
}
