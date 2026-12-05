package in.rks.academy.online;

import com.fasterxml.jackson.databind.JsonNode;
import in.rks.academy.common.ApiException;
import in.rks.academy.config.AppProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Cashfree Payment Gateway over its REST API (orders and payments). The keys are sent only to Cashfree, over
 * HTTPS, and never logged. See https://www.cashfree.com/docs/api-reference/payments/overview.
 */
@Component
public class HttpCashfreeGateway implements CashfreeGateway {

    private static final Logger log = LoggerFactory.getLogger(HttpCashfreeGateway.class);
    private static final String SANDBOX = "https://sandbox.cashfree.com/pg";
    private static final String PRODUCTION = "https://api.cashfree.com/pg";

    private final AppProperties.Payments.Cashfree config;
    private final RestClient client;

    public HttpCashfreeGateway(AppProperties props, RestClient.Builder builder) {
        this.config = props.payments() == null ? new AppProperties.Payments.Cashfree("sandbox", null, null, null)
                : props.payments().cashfree();
        var timeouts = new SimpleClientHttpRequestFactory();
        timeouts.setConnectTimeout(5_000);
        timeouts.setReadTimeout(15_000);
        RestClient.Builder b = builder.baseUrl(config.production() ? PRODUCTION : SANDBOX).requestFactory(timeouts);
        if (config.configured()) {
            b = b.defaultHeader("x-client-id", config.appId())
                    .defaultHeader("x-client-secret", config.secretKey())
                    .defaultHeader("x-api-version", config.apiVersion() == null ? "2023-08-01" : config.apiVersion());
        }
        this.client = b.build();
    }

    @Override
    public boolean enabled() {
        return config.configured();
    }

    @Override
    public String mode() {
        return config.production() ? "production" : "sandbox";
    }

    @Override
    public CreatedOrder createOrder(NewOrder order) {
        Map<String, Object> customer = new LinkedHashMap<>();
        customer.put("customer_id", order.customerId());
        customer.put("customer_phone", order.customerPhone());
        if (order.customerName() != null) {
            customer.put("customer_name", order.customerName());
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("order_id", order.orderId());
        body.put("order_amount", order.amount());
        body.put("order_currency", "INR");
        body.put("customer_details", customer);
        body.put("order_meta", Map.of("return_url", order.returnUrl(), "notify_url", order.notifyUrl()));
        body.put("order_expiry_time", order.expiresAt().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        body.put("order_note", "RKS Sports Academy fees");
        try {
            JsonNode res = client.post().uri("/orders").contentType(MediaType.APPLICATION_JSON).body(body)
                    .retrieve().body(JsonNode.class);
            if (res == null || res.path("payment_session_id").asText("").isBlank()) {
                throw new IllegalStateException("Cashfree returned no payment session");
            }
            return new CreatedOrder(res.path("cf_order_id").asText(null), res.path("payment_session_id").asText());
        } catch (RestClientResponseException e) {
            log.warn("Cashfree refused order {}: {} {}", order.orderId(), e.getStatusCode(), e.getResponseBodyAsString());
            throw unavailable();
        } catch (RestClientException | IllegalStateException e) {
            log.warn("Cashfree order {} failed", order.orderId(), e);
            throw unavailable();
        }
    }

    @Override
    public RemoteOrder fetchOrder(String orderId) {
        JsonNode order = client.get().uri("/orders/{id}", orderId).retrieve().body(JsonNode.class);
        if (order == null) {
            return null;
        }
        RemotePayment success = null;
        if ("PAID".equals(order.path("order_status").asText())) {
            JsonNode payments = client.get().uri("/orders/{id}/payments", orderId).retrieve().body(JsonNode.class);
            if (payments != null) {
                for (JsonNode p : payments) {
                    if ("SUCCESS".equals(p.path("payment_status").asText())) {
                        success = new RemotePayment(p.path("cf_payment_id").asText(null),
                                p.path("payment_amount").decimalValue(), p.path("payment_group").asText(null),
                                parseTime(p.path("payment_time").asText(null)));
                        break;
                    }
                }
            }
        }
        return new RemoteOrder(order.path("order_status").asText(""), order.path("order_amount").decimalValue(),
                success);
    }

    /** Cashfree signs Base64(HMAC-SHA256(timestamp + rawBody)) with the secret key. Compared in constant time. */
    @Override
    public boolean verifyWebhook(String rawBody, String timestamp, String signature) {
        if (!config.configured() || rawBody == null || timestamp == null || signature == null) {
            return false;
        }
        byte[] expected = sign(config.secretKey(), timestamp + rawBody).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8));
    }

    static String sign(String secret, String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getEncoder().encodeToString(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static OffsetDateTime parseTime(String value) {
        try {
            return value == null ? null : OffsetDateTime.parse(value);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static ApiException unavailable() {
        return ApiException.conflict("PAYMENT_UNAVAILABLE",
                "Online payment isn't available right now. Please try again in a few minutes, or pay at the academy.");
    }
}
