package in.rks.academy.online;

import in.rks.academy.common.BaseEntity;
import in.rks.academy.family.FamilyAccount;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.Setter;

/** A family's online payment for exactly what was due when they pressed Pay. */
@Getter
@Setter
@Entity
@Table(name = "online_order")
public class OnlineOrder extends BaseEntity {

    /**
     * ACTIVE: waiting. PAID: recorded. NEEDS_REVIEW: paid but not fully recordable. RESOLVED: a NEEDS_REVIEW the
     * owner has sorted out (refunded or recorded by hand). FAILED: expired unpaid.
     */
    public enum Status { ACTIVE, PAID, NEEDS_REVIEW, RESOLVED, FAILED }

    /** Our id, sent to the gateway as its order_id. */
    @Column(name = "order_id", nullable = false, unique = true, updatable = false)
    private String orderId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "family_account_id")
    private FamilyAccount account;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.ACTIVE;

    @Column(name = "cf_order_id")
    private String cfOrderId;

    @Column(name = "payment_session_id")
    private String paymentSessionId;

    @Column(name = "cf_payment_id")
    private String cfPaymentId;

    @Column(name = "payment_method")
    private String paymentMethod;

    @Column(name = "paid_at")
    private OffsetDateTime paidAt;

    /** For the owner when something needs attention, e.g. a fee that was collected at the desk meanwhile. */
    private String note;

    /** When the owner marked a NEEDS_REVIEW order as sorted. */
    @Column(name = "resolved_at")
    private OffsetDateTime resolvedAt;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id")
    private List<OnlineOrderItem> items = new ArrayList<>();

    public void addItem(OnlineOrderItem item) {
        item.setOrder(this);
        items.add(item);
    }
}
