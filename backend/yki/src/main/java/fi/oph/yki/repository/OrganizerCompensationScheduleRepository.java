package fi.oph.yki.repository;

import fi.oph.yki.model.OrganizerCompensationSchedule;
import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface OrganizerCompensationScheduleRepository extends JpaRepository<OrganizerCompensationSchedule, Long> {
  @EntityGraph(attributePaths = "rates")
  List<OrganizerCompensationSchedule> findAllByOrderByEffectiveFromAsc();
}
