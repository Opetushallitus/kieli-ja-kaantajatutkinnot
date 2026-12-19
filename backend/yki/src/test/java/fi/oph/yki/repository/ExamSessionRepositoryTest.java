package fi.oph.yki.repository;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fi.oph.yki.Factory;
import fi.oph.yki.PostgresTestcontainerConfig;
import fi.oph.yki.model.ExamDate;
import fi.oph.yki.model.ExamSession;
import jakarta.annotation.Resource;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

@DataJpaTest
@ActiveProfiles("test-postgres")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestcontainerConfig.class)
class ExamSessionRepositoryTest {

  @Resource
  private ExamSessionRepository examSessionRepository;

  @Resource
  private TestEntityManager entityManager;

  // Dates are kept several days clear of both ends of the window. The query reads the database's
  // now() and within_dt_range's 10:00/16:00 Helsinki cut-offs, while these fixtures use the JVM's
  // LocalDate.now(), and the two need not agree near midnight.

  @Test
  public void testSessionWithOpenRegistrationIsIncludedInStatistics() {
    final LocalDate today = LocalDate.now();
    final ExamSession session = persistSession(today.minusDays(3), today.plusDays(3), today.plusDays(30));

    assertTrue(examSessionRepository.findExamSessionIdsForStatistics().contains(session.getId()));
  }

  @Test
  public void testSessionWithClosedRegistrationBeforeExamIsIncludedInStatistics() {
    final LocalDate today = LocalDate.now();
    final ExamSession session = persistSession(today.minusDays(30), today.minusDays(10), today.plusDays(10));

    assertTrue(examSessionRepository.findExamSessionIdsForStatistics().contains(session.getId()));
  }

  @Test
  public void testSessionWithRegistrationNotYetOpenIsNotIncludedInStatistics() {
    final LocalDate today = LocalDate.now();
    final ExamSession session = persistSession(today.plusDays(3), today.plusDays(10), today.plusDays(30));

    assertFalse(examSessionRepository.findExamSessionIdsForStatistics().contains(session.getId()));
  }

  @Test
  public void testSessionWithExamPassedIsNotIncludedInStatistics() {
    final LocalDate today = LocalDate.now();
    final ExamSession session = persistSession(today.minusDays(60), today.minusDays(30), today.minusDays(3));

    assertFalse(examSessionRepository.findExamSessionIdsForStatistics().contains(session.getId()));
  }

  private ExamSession persistSession(
    final LocalDate registrationStartDate,
    final LocalDate registrationEndDate,
    final LocalDate examDate
  ) {
    final ExamDate date = Factory.examDate();
    date.setRegistrationStartDate(registrationStartDate);
    date.setRegistrationEndDate(registrationEndDate);
    date.setExamDate(examDate);
    entityManager.persist(date);

    final ExamSession session = Factory.examSession(date);
    entityManager.persist(session);
    entityManager.flush();

    return session;
  }
}
