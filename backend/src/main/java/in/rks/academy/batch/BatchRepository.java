package in.rks.academy.batch;

import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface BatchRepository extends JpaRepository<Batch, Long> {

    @EntityGraph(attributePaths = "coach")
    @Query("select b from Batch b where b.active = true order by b.startTime, b.name")
    List<Batch> findAllActive();

    @EntityGraph(attributePaths = "coach")
    @Query("select b from Batch b order by b.active desc, b.startTime, b.name")
    List<Batch> findAllForAdmin();



    long countByCoachIdAndActiveTrue(Long coachId);
}
