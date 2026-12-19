package fi.oph.yki.repository;

import fi.oph.yki.model.RegistrationChangeEvent;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface RegistrationChangeEventRepository extends JpaRepository<RegistrationChangeEvent, Long> {
  /**
   * As legacy {@code select-unprocessed-change-events-for-exam-session}. A relocation is an event of
   * both sessions, so the original session also matches.
   */
  @Query(
    "SELECT e FROM RegistrationChangeEvent e" +
    " WHERE (e.examSessionId = :examSessionId OR e.originalExamSessionId = :examSessionId)" +
    " AND e.id > :afterEventId" +
    " ORDER BY e.id"
  )
  List<RegistrationChangeEvent> findForExamSessionAfter(
    @Param("examSessionId") long examSessionId,
    @Param("afterEventId") long afterEventId
  );
}
