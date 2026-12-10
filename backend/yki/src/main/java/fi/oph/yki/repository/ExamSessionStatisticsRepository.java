package fi.oph.yki.repository;

import fi.oph.yki.model.ExamSessionStatistics;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ExamSessionStatisticsRepository extends JpaRepository<ExamSessionStatistics, Long> {
  /**
   * The newest row, whichever backend wrote it. As legacy {@code select-exam-sessions-for-statistics-sync}:
   * newest by id.
   */
  Optional<ExamSessionStatistics> findFirstByExamSessionIdOrderByIdDesc(long examSessionId);
}
