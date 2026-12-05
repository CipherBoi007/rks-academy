package in.rks.academy.online;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import in.rks.academy.billing.BillingDtos.PaymentDto;
import in.rks.academy.billing.BillingDtos.QuoteDto;
import in.rks.academy.billing.BillingDtos.RecordPaymentRequest;
import in.rks.academy.billing.BillingService;
import in.rks.academy.billing.Payment;
import in.rks.academy.billing.PaymentRepository;
import in.rks.academy.billing.PaymentService;
import in.rks.academy.billing.PolicyService;
import in.rks.academy.common.ApiException;
import in.rks.academy.common.Refs.PlayerRef;
import in.rks.academy.config.AppProperties;
import in.rks.academy.family.FamilyAccount;
import in.rks.academy.family.FamilyAccountRepository;
import in.rks.academy.family.FamilyPrincipal;
import in.rks.academy.family.FamilyService;
import in.rks.academy.family.PaymentReportRepository;
import in.rks.academy.player.Player;
import in.rks.academy.player.PlayerRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.security.SecureRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Online fee payment through Cashfree.
 *
 * <ol>
 *   <li><b>Pay</b>: the server works out exactly what the family owes now (fee periods and any membership fee),
 *       saves it as an order and opens a Cashfree checkout for that amount. The browser never sends an amount.</li>
 *   <li><b>Confirmation</b>: Cashfree's webhook (signature checked) or the family's return to the app only
 *       trigger a check. The order is settled only after asking Cashfree's API that it is PAID for exactly
 *       the order's amount.</li>
 *   <li><b>Settling</b>: each item becomes an ordinary ONLINE payment with a receipt, under a row lock, so a
 *       webhook and a status check arriving together record it once. If a fee was collected some other way
 *       meanwhile, nothing is recorded twice: the order is flagged for the owner to refund.</li>
 *   <li><b>Safety net</b>: a background check settles orders whose webhook never arrived.</li>
 * </ol>
 */
@Service
public class OnlinePaymentService {

    private static final Logger log = LoggerFactory.getLogger(OnlinePaymentService.class);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final Duration ORDER_LIFETIME = Duration.ofMinutes(30);
    private static final Duration REUSE_WINDOW = Duration.ofMinutes(20);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ObjectMapper JSON = new ObjectMapper();

    /** What the browser needs to open Cashfree's checkout. */
    public record Checkout(String orderId, String paymentSessionId, String mode) {
    }

    public record ItemDto(Payment.Kind kind, PlayerRef player, LocalDate periodFrom, BigDecimal amount,
                          String receiptNo) {
    }

    /** holderName and holderMobile are filled for the owner only. */
    public record OrderDto(String orderId, OnlineOrder.Status status, BigDecimal amount, OffsetDateTime createdAt,
                           OffsetDateTime paidAt, String paymentMethod, String cfPaymentId, String note,
                           String holderName, String holderMobile, List<ItemDto> items) {
    }

    private final OnlineOrderRepository orders;
    private final CashfreeGateway gateway;
    private final FamilyAccountRepository accounts;
    private final PlayerRepository players;
    private final PaymentReportRepository reports;
    private final PaymentRepository paymentRows;
    private final PaymentService payments;
    private final BillingService billing;
    private final PolicyService policies;
    private final AppProperties props;
    private final TransactionTemplate tx;
    private final Clock clock;

    public OnlinePaymentService(OnlineOrderRepository orders, CashfreeGateway gateway,
                                FamilyAccountRepository accounts, PlayerRepository players,
                                PaymentReportRepository reports, PaymentRepository paymentRows,
                                PaymentService payments, BillingService billing, PolicyService policies,
                                AppProperties props, TransactionTemplate tx, Clock clock) {
        this.orders = orders;
        this.gateway = gateway;
        this.accounts = accounts;
        this.players = players;
        this.reports = reports;
        this.paymentRows = paymentRows;
        this.payments = payments;
        this.billing = billing;
        this.policies = policies;
        this.props = props;
        this.tx = tx;
        this.clock = clock;
    }

    public boolean enabled() {
        return gateway.enabled();
    }

    // ---- The family's side ----------------------------------------------------------------------------------

    /** Opens a checkout for everything the family owes now. Reuses a recent unpaid order for the same dues. */
    @Transactional
    public Checkout start() {
        if (!gateway.enabled()) {
            throw ApiException.rule("ONLINE_PAYMENT_OFF", "Online payment isn't set up yet. Please pay at the academy.");
        }
        FamilyPrincipal me = FamilyService.current();
        FamilyAccount account = accounts.lockById(me.accountId())
                .orElseThrow(() -> ApiException.notFound("Family", "session"));
        List<Player> family = players.findByContactMobileAndActiveTrueOrderByJoinDateAsc(me.mobile());
        List<OnlineOrderItem> items = dueItems(family);
        if (items.isEmpty()) {
            throw ApiException.conflict("NOTHING_DUE", "There are no fees due right now.");
        }
        BigDecimal total = items.stream().map(OnlineOrderItem::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);

        OffsetDateTime now = OffsetDateTime.now(clock);
        String wanted = signature(items);
        for (OnlineOrder open : orders.findByAccountIdAndStatusAndCreatedAtAfter(account.getId(),
                OnlineOrder.Status.ACTIVE, now.minus(REUSE_WINDOW))) {
            if (open.getAmount().compareTo(total) == 0 && wanted.equals(signature(open.getItems()))) {
                return new Checkout(open.getOrderId(), open.getPaymentSessionId(), gateway.mode());
            }
        }

        OnlineOrder order = new OnlineOrder();
        order.setOrderId("rks_" + HexFormat.of().formatHex(randomBytes()));
        order.setAccount(account);
        order.setAmount(total);
        items.forEach(order::addItem);
        String site = props.frontendOrigin().replaceAll("/+$", "");
        CashfreeGateway.CreatedOrder created = gateway.createOrder(new CashfreeGateway.NewOrder(
                order.getOrderId(), total, "family_" + account.getId(), account.getMobile(),
                FamilyService.holderName(family),
                site + "/family/fees?order=" + order.getOrderId(),
                site + "/api/webhooks/cashfree",
                now.plus(ORDER_LIFETIME)));
        order.setCfOrderId(created.cfOrderId());
        order.setPaymentSessionId(created.paymentSessionId());
        orders.save(order);
        return new Checkout(order.getOrderId(), created.paymentSessionId(), gateway.mode());
    }

    /** The family's own order, checked with Cashfree if it is still waiting (they just came back from paying). */
    public OrderDto status(String orderId) {
        FamilyPrincipal me = FamilyService.current();
        OnlineOrder order = orders.findByOrderId(orderId)
                .filter(o -> o.getAccount().getId() == me.accountId())
                .orElseThrow(() -> ApiException.notFound("Payment", orderId));
        if (order.getStatus() == OnlineOrder.Status.ACTIVE) {
            check(orderId);
        }
        return tx.execute(s -> toDto(orders.findByOrderId(orderId).orElseThrow(), false));
    }

    // ---- Confirmation -----------------------------------------------------------------------------------------

    /**
     * A Cashfree webhook. Its signature must verify; even then its contents are not trusted: it only names the
     * order to check with Cashfree's API.
     */
    public void webhook(String rawBody, String timestamp, String signature) {
        if (!gateway.verifyWebhook(rawBody, timestamp, signature)) {
            throw new ApiException(org.springframework.http.HttpStatus.UNAUTHORIZED, "BAD_SIGNATURE",
                    "Webhook signature doesn't match");
        }
        String orderId;
        try {
            JsonNode body = JSON.readTree(rawBody);
            orderId = body.path("data").path("order").path("order_id").asText(null);
        } catch (Exception e) {
            return;
        }
        if (orderId != null && orders.findByOrderId(orderId).isPresent()) {
            check(orderId);
        }
    }

    /** The owner has refunded a flagged payment in Cashfree or recorded it by hand: it leaves the attention list. */
    @Transactional
    public OrderDto resolve(String orderId) {
        OnlineOrder order = orders.lockByOrderId(orderId)
                .orElseThrow(() -> ApiException.notFound("Online payment", orderId));
        if (order.getStatus() != OnlineOrder.Status.NEEDS_REVIEW) {
            throw ApiException.conflict("NOTHING_TO_RESOLVE", "This online payment doesn't need sorting out");
        }
        order.setStatus(OnlineOrder.Status.RESOLVED);
        order.setResolvedAt(OffsetDateTime.now(clock));
        return toDto(order, true);
    }

    /** Catches orders whose webhook never arrived (a sleeping server, a network hiccup). */
    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT2M")
    public void reconcile() {
        if (!gateway.enabled()) {
            return;
        }
        for (String orderId : orders.findActiveCreatedBefore(OffsetDateTime.now(clock).minusMinutes(2))) {
            try {
                check(orderId);
            } catch (RuntimeException e) {
                log.warn("Couldn't check online order {} with Cashfree", orderId, e);
            }
        }
    }

    /** Asks Cashfree about the order and settles it if it was paid. Safe to call any number of times. */
    void check(String orderId) {
        CashfreeGateway.RemoteOrder remote;
        try {
            remote = gateway.fetchOrder(orderId);
        } catch (RuntimeException e) {
            log.warn("Couldn't fetch online order {} from Cashfree", orderId, e);
            return;
        }
        if (remote == null) {
            return;
        }
        try {
            tx.executeWithoutResult(s -> settle(orderId, remote));
        } catch (ApiException e) {
            // Something unexpected stopped the recording, and it was rolled back whole. Flag it rather than retry.
            log.warn("Online order {} was paid but couldn't be recorded: {}", orderId, e.getMessage());
            tx.executeWithoutResult(s -> orders.lockByOrderId(orderId)
                    .filter(o -> o.getStatus() == OnlineOrder.Status.ACTIVE)
                    .ifPresent(o -> {
                        o.setStatus(OnlineOrder.Status.NEEDS_REVIEW);
                        o.setCfPaymentId(remote.payment() == null ? null : remote.payment().cfPaymentId());
                        o.setPaidAt(OffsetDateTime.now(clock));
                        o.setNote(limit("Paid in Cashfree, but nothing could be recorded: " + e.getMessage()
                                + ". Record it from the player's page, or refund it in Cashfree."));
                    }));
        }
    }

    private void settle(String orderId, CashfreeGateway.RemoteOrder remote) {
        OnlineOrder order = orders.lockByOrderId(orderId).orElse(null);
        if (order == null || order.getStatus() != OnlineOrder.Status.ACTIVE) {
            return; // unknown, or already settled by a webhook or check that got here first
        }
        if (remote.closedUnpaid() || (!remote.paid() && expired(order))) {
            order.setStatus(OnlineOrder.Status.FAILED);
            return;
        }
        if (!remote.paid()) {
            return; // still waiting for the family
        }
        CashfreeGateway.RemotePayment paid = remote.payment();
        order.setCfPaymentId(paid.cfPaymentId());
        order.setPaymentMethod(paid.method());
        order.setPaidAt(paid.time() == null ? OffsetDateTime.now(clock) : paid.time());
        if (paid.amount() == null || paid.amount().compareTo(order.getAmount()) != 0) {
            order.setStatus(OnlineOrder.Status.NEEDS_REVIEW);
            order.setNote("Cashfree reports " + paid.amount() + " paid for an order of " + order.getAmount()
                    + ". Check the payment in Cashfree; nothing was recorded.");
            return;
        }
        // The day it was paid in India, never after the academy's business date.
        LocalDate paidAt = order.getPaidAt().atZoneSameInstant(IST).toLocalDate();
        LocalDate paidOn = paidAt.isAfter(billing.today()) ? billing.today() : paidAt;
        String note = "Paid online, Cashfree payment " + paid.cfPaymentId();
        List<String> problems = new ArrayList<>();
        // Expected cases are checked first, without throwing: an exception inside this transaction would roll back
        // every item (check() then flags the order instead).
        for (OnlineOrderItem item : order.getItems()) {
            Player p = item.getPlayer();
            if (!p.isActive()) {
                problems.add(p.getName() + " has left the academy");
                continue;
            }
            if (item.getKind() == Payment.Kind.MEMBERSHIP) {
                if (p.getMembership() != Player.Membership.DUE) {
                    problems.add(p.getName() + "'s membership fee was already paid");
                    continue;
                }
            } else if (!payments.quote(p.getId(), paidOn).periodFrom().equals(item.getPeriodFrom())) {
                problems.add(p.getName() + "'s fee for " + item.getPeriodFrom().format(MONTH) + " was already recorded");
                continue;
            }
            PaymentDto recorded = payments.recordAutomatically(new RecordPaymentRequest(p.getId(), item.getKind(),
                    Payment.Mode.ONLINE, paidOn, item.getAmount(), note));
            item.setPayment(paymentRows.getReferenceById(recorded.id()));
        }
        if (problems.isEmpty()) {
            order.setStatus(OnlineOrder.Status.PAID);
        } else {
            order.setStatus(OnlineOrder.Status.NEEDS_REVIEW);
            BigDecimal unrecorded = order.getItems().stream().filter(i -> i.getPayment() == null)
                    .map(OnlineOrderItem::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            order.setNote(limit(String.join("; ", problems) + ". Refund " + unrecorded
                    + " in Cashfree if it was paid twice."));
        }
    }

    // ---- The owner's side -------------------------------------------------------------------------------------

    /** Orders needing attention, then online payments of the last 30 days, newest first. */
    @Transactional(readOnly = true)
    public List<OrderDto> forOwner() {
        return orders.findForOwner(OffsetDateTime.now(clock).minusDays(30)).stream()
                .sorted(java.util.Comparator
                        .comparing((OnlineOrder o) -> o.getStatus() != OnlineOrder.Status.NEEDS_REVIEW)
                        .thenComparing(o -> o.getPaidAt() == null ? o.getCreatedAt() : o.getPaidAt(),
                                java.util.Comparator.reverseOrder()))
                .map(o -> toDto(o, true))
                .toList();
    }

    // ---- Helpers ----------------------------------------------------------------------------------------------

    /** Every fee period and membership fee the family owes now, priced by the server. */
    private List<OnlineOrderItem> dueItems(List<Player> family) {
        Map<Long, BillingService.FeeState> states = billing.feeStates(family);
        // A payment already reported by UPI and waiting for the owner isn't charged again.
        Set<Long> reported = family.isEmpty() ? Set.of()
                : new HashSet<>(reports.playersInPendingReports(family.stream().map(Player::getId).toList()));
        LocalDate today = billing.today();
        List<OnlineOrderItem> items = new ArrayList<>();
        for (Player p : family) {
            if (reported.contains(p.getId())) {
                continue;
            }
            if (states.get(p.getId()).due()) {
                QuoteDto quote = payments.quote(p.getId(), today);
                OnlineOrderItem item = new OnlineOrderItem();
                item.setPlayer(p);
                item.setPeriodFrom(quote.periodFrom());
                item.setAmount(quote.total());
                items.add(item);
            }
            if (p.getMembership() == Player.Membership.DUE) {
                OnlineOrderItem item = new OnlineOrderItem();
                item.setPlayer(p);
                item.setKind(Payment.Kind.MEMBERSHIP);
                item.setAmount(policies.membershipFeeOn(today));
                items.add(item);
            }
        }
        items.removeIf(i -> i.getAmount().signum() <= 0);
        return items;
    }

    private boolean expired(OnlineOrder order) {
        return order.getCreatedAt().plus(ORDER_LIFETIME).plusMinutes(15).isBefore(OffsetDateTime.now(clock));
    }

    private static String signature(List<OnlineOrderItem> items) {
        return items.stream()
                .map(i -> i.getPlayer().getId() + ":" + i.getKind() + ":" + i.getPeriodFrom() + ":" + i.getAmount().stripTrailingZeros())
                .sorted()
                .reduce("", (a, b) -> a + "|" + b);
    }

    /** Notes are stored in a 500-character column. */
    private static String limit(String text) {
        return text.length() > 500 ? text.substring(0, 497) + "..." : text;
    }

    private static byte[] randomBytes() {
        byte[] bytes = new byte[12];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private OrderDto toDto(OnlineOrder o, boolean forOwner) {
        List<ItemDto> items = o.getItems().stream()
                .map(i -> new ItemDto(i.getKind(), PlayerRef.of(i.getPlayer()), i.getPeriodFrom(), i.getAmount(),
                        i.getPayment() == null ? null : i.getPayment().getReceiptNo()))
                .toList();
        String holder = forOwner && !o.getItems().isEmpty() ? o.getItems().get(0).getPlayer().getContactName() : null;
        return new OrderDto(o.getOrderId(), o.getStatus(), o.getAmount(), o.getCreatedAt(), o.getPaidAt(),
                o.getPaymentMethod(), forOwner ? o.getCfPaymentId() : null, forOwner ? o.getNote() : null, holder,
                forOwner ? o.getAccount().getMobile() : null, items);
    }
}
