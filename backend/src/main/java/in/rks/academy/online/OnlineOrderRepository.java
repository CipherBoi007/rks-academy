package in.rks.academy.online;

import jakarta.persistence.LockModeType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface OnlineOrderRepository extends JpaRepository<OnlineOrder, Long> {

    /** Serialises settling an order, so a webhook and a status check arriving together record it once. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from OnlineOrder o where o.orderId = :orderId")
    Optional<OnlineOrder> lockByOrderId(String orderId);

    @EntityGraph(attributePaths = {"items", "items.player", "items.payment"})
    Optional<OnlineOrder> findByOrderId(String orderId);

    /** A family's unpaid orders, to reuse one for the same dues instead of opening another. */
    @EntityGraph(attributePaths = {"items", "items.player"})
    List<OnlineOrder> findByAccountIdAndStatusAndCreatedAtAfter(long accountId, OnlineOrder.Status status,
                                                              OffsetDateTime after);

    /** Orders still waiting, for the background check that catches missed webhooks. */
    @Query("select o.orderId from OnlineOrder o where o.status = in.rks.academy.online.OnlineOrder.Status.ACTIVE "
            + "and o.createdAt < :before")
    List<String> findActiveCreatedBefore(OffsetDateTime before);

    /** For the owner: orders needing attention, then the rest of the last few weeks, newest first. */
    @EntityGraph(attributePaths = {"account", "items", "items.player", "items.payment"})
    @Query("""
            select distinct o from OnlineOrder o
            where o.status = in.rks.academy.online.OnlineOrder.Status.NEEDS_REVIEW
               or (o.status in (in.rks.academy.online.OnlineOrder.Status.PAID,
                                in.rks.academy.online.OnlineOrder.Status.RESOLVED) and o.paidAt >= :since)
            """)
    List<OnlineOrder> findForOwner(OffsetDateTime since);
}
