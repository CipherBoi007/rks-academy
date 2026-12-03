package in.rks.academy.facility;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.util.Set;
import org.junit.jupiter.api.Test;

class FacilityRulesTest {

    @Test
    void daysAreStoredInWeekOrder() {
        assertThat(FacilityService.daysToColumn(Set.of(DayOfWeek.SATURDAY, DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY)))
                .isEqualTo("MON,WED,SAT");
    }
}
