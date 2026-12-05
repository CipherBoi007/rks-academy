package in.rks.academy.online;

import in.rks.academy.billing.Payment;
import in.rks.academy.common.BaseEntity;
import in.rks.academy.player.Player;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/** One thing an online order pays for: a fee period, or the one-time membership fee. */
@Getter
@Setter
@Entity
@Table(name = "online_order_item")
public class OnlineOrderItem extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id")
    private OnlineOrder order;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "player_id")
    private Player player;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Payment.Kind kind = Payment.Kind.FEE;

    @Column(name = "period_from")
    private LocalDate periodFrom;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    /** The recorded payment, once the gateway confirmed the order. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "payment_id")
    private Payment payment;
}
