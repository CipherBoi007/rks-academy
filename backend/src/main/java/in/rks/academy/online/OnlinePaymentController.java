package in.rks.academy.online;

import in.rks.academy.online.OnlinePaymentService.OrderDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Online payments: the owner's view, and Cashfree's webhook. The family's side is in FamilyController. */
@Tag(name = "Online payments")
@RestController
public class OnlinePaymentController {

    private final OnlinePaymentService online;

    public OnlinePaymentController(OnlinePaymentService online) {
        this.online = online;
    }

    @Operation(summary = "Online payments that need attention, then those of the last 30 days")
    @PreAuthorize("hasRole('OWNER')")
    @GetMapping("/api/v1/online-payments")
    public List<OrderDto> list() {
        return online.forOwner();
    }

    @Operation(summary = "Mark a flagged online payment as sorted (refunded in Cashfree or recorded by hand)")
    @PreAuthorize("hasRole('OWNER')")
    @PostMapping("/api/v1/online-payments/{orderId:[A-Za-z0-9_-]{3,45}}/resolve")
    public OrderDto resolve(@PathVariable String orderId) {
        return online.resolve(orderId);
    }

    /**
     * Cashfree's payment notification. Reached through the web app (which adds the proxy key), and accepted only
     * with a valid Cashfree signature over the raw body. It names an order; the order is then checked with
     * Cashfree's API before anything is recorded.
     */
    @Operation(summary = "Cashfree webhook (signed). Not for direct use.")
    @PostMapping("/api/v1/webhooks/cashfree")
    public ResponseEntity<Void> webhook(@RequestBody String rawBody,
                                        @RequestHeader(value = "x-webhook-timestamp", required = false) String timestamp,
                                        @RequestHeader(value = "x-webhook-signature", required = false) String signature) {
        online.webhook(rawBody, timestamp, signature);
        return ResponseEntity.ok().build();
    }
}
