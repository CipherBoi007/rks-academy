package in.rks.academy.online;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * The payment gateway, as the rest of the app sees it. Only {@link HttpCashfreeGateway} talks to Cashfree; tests
 * replace this interface.
 */
public interface CashfreeGateway {

    /** False until both API keys are set: online payment is then off and families pay as before. */
    boolean enabled();

    /** "sandbox" or "production", for the browser checkout. */
    String mode();

    CreatedOrder createOrder(NewOrder order);

    /** The order as Cashfree has it now, with its successful payment if there is one. Never trusts the caller. */
    RemoteOrder fetchOrder(String orderId);

    /** Whether a webhook really came from Cashfree: its signature over the timestamp and the raw body. */
    boolean verifyWebhook(String rawBody, String timestamp, String signature);

    record NewOrder(String orderId, BigDecimal amount, String customerId, String customerPhone, String customerName,
                    String returnUrl, String notifyUrl, OffsetDateTime expiresAt) {
    }

    record CreatedOrder(String cfOrderId, String paymentSessionId) {
    }

    /** status: Cashfree's order_status (ACTIVE, PAID, EXPIRED, TERMINATED, ...). payment: the SUCCESS payment. */
    record RemoteOrder(String status, BigDecimal amount, RemotePayment payment) {
        public boolean paid() {
            return "PAID".equals(status) && payment != null;
        }

        public boolean closedUnpaid() {
            return "EXPIRED".equals(status) || "TERMINATED".equals(status);
        }
    }

    record RemotePayment(String cfPaymentId, BigDecimal amount, String method, OffsetDateTime time) {
    }
}
