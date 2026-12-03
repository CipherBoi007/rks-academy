package in.rks.academy.dashboard;

import in.rks.academy.attendance.AttendanceRecord;
import in.rks.academy.attendance.AttendanceRepository;
import in.rks.academy.batch.Batch;
import in.rks.academy.batch.BatchRepository;
import in.rks.academy.billing.BillingDtos.PaymentsSummary;
import in.rks.academy.billing.PaymentService;
import in.rks.academy.common.Refs.CourtRef;
import in.rks.academy.court.Court;
import in.rks.academy.player.Player;
import in.rks.academy.player.PlayerRepository;
import in.rks.academy.security.CurrentUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class DashboardService {

    public enum SlotStatus { DONE, LIVE, UPCOMING }

    /** Fee fields are null for coaches. */
    public record Summary(LocalDate date, long activePlayers, long newThisMonth, long presentToday,
                          long markedToday, int attendancePct, BigDecimal collectedThisMonth,
                          Long paymentsThisMonth, BigDecimal pendingDues, Long duePlayers) {
    }

    /** How many of a batch's players train on one court. */
    public record CourtCount(CourtRef court, long players) {
    }

    /** One batch running today, in time order, with its players split by court. */
    public record Slot(long batchId, String batchName, LocalTime startTime, LocalTime endTime, SlotStatus status,
                       String coachName, long playerCount, List<CourtCount> courts) {
    }

    private final PlayerRepository players;
    private final AttendanceRepository attendance;
    private final BatchRepository batches;
    private final PaymentService payments;
    private final Clock clock;

    public DashboardService(PlayerRepository players, AttendanceRepository attendance, BatchRepository batches,
                            PaymentService payments, Clock clock) {
        this.players = players;
        this.attendance = attendance;
        this.batches = batches;
        this.payments = payments;
        this.clock = clock;
    }

    public Summary summary() {
        LocalDate today = LocalDate.now(clock);
        long marked = attendance.countByDate(today);
        long present = attendance.countByDateAndStatus(today, AttendanceRecord.Status.PRESENT);
        int pct = marked == 0 ? 0 : (int) Math.round(present * 100.0 / marked);
        long active = players.countByActiveTrue();
        long joined = players.countByActiveTrueAndJoinDateGreaterThanEqual(today.withDayOfMonth(1));
        if (!CurrentUser.canSeeFees()) {
            return new Summary(today, active, joined, present, marked, pct, null, null, null, null);
        }
        PaymentsSummary fees = payments.summary(YearMonth.from(today));
        return new Summary(today, active, joined, present, marked, pct, fees.collected(), fees.paymentCount(),
                fees.pending(), fees.dueCount());
    }

    /** Today's batches in time order, with live status from the time of day and their players per court. */
    public List<Slot> todayBatches() {
        LocalDateTime now = LocalDateTime.now(clock);
        List<Batch> today = batches.findAllActive().stream().filter(b -> b.runsOn(now.getDayOfWeek())).toList();
        Map<Long, List<Player>> byBatch = players.findByActiveTrue().stream()
                .collect(Collectors.groupingBy(p -> p.getBatch().getId()));
        return today.stream().map(b -> {
            List<Player> roster = byBatch.getOrDefault(b.getId(), List.of());
            List<CourtCount> courts = roster.stream()
                    .collect(Collectors.groupingBy(Player::getCourt, Collectors.counting()))
                    .entrySet().stream()
                    .sorted(Comparator.comparing((Map.Entry<Court, Long> e) -> e.getKey().getSortOrder())
                            .thenComparing(e -> e.getKey().getName()))
                    .map(e -> new CourtCount(CourtRef.of(e.getKey()), e.getValue()))
                    .toList();
            return new Slot(b.getId(), b.getName(), b.getStartTime(), b.getEndTime(), status(b, now.toLocalTime()),
                    b.getCoach().getName(), roster.size(), courts);
        }).toList();
    }

    private static SlotStatus status(Batch b, LocalTime now) {
        if (now.isBefore(b.getStartTime())) {
            return SlotStatus.UPCOMING;
        }
        return now.isBefore(b.getEndTime()) ? SlotStatus.LIVE : SlotStatus.DONE;
    }
}
