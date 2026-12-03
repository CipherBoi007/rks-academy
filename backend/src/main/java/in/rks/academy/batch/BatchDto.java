package in.rks.academy.batch;

import in.rks.academy.coach.Coach;
import in.rks.academy.common.Names;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;

/** A training batch: when it runs and who coaches it. Courts belong to players, not batches. */
public record BatchDto(long id, String name, CoachDto coach, LocalTime startTime, LocalTime endTime,
                       List<DayOfWeek> days, long playerCount, boolean active) {

    public record CoachDto(long id, String name, String title, String initials) {
        public static CoachDto of(Coach c) {
            return new CoachDto(c.getId(), c.getName(), c.getTitle(), Names.initials(c.getName()));
        }
    }

    public static BatchDto of(Batch b, long playerCount) {
        return new BatchDto(b.getId(), b.getName(), CoachDto.of(b.getCoach()), b.getStartTime(), b.getEndTime(),
                List.copyOf(b.days()), playerCount, b.isActive());
    }
}
