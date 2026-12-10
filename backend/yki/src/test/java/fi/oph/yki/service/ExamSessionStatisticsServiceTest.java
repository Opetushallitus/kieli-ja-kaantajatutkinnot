package fi.oph.yki.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import fi.oph.yki.Factory;
import fi.oph.yki.PostgresTestcontainerConfig;
import fi.oph.yki.model.ExamDate;
import fi.oph.yki.model.ExamSession;
import fi.oph.yki.model.ExamSessionStatistics;
import fi.oph.yki.model.Person;
import fi.oph.yki.model.Registration;
import fi.oph.yki.model.RegistrationChangeEvent;
import fi.oph.yki.model.type.RegistrationKind;
import fi.oph.yki.model.type.RegistrationState;
import fi.oph.yki.repository.ExamSessionStatisticsRepository;
import jakarta.annotation.Resource;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * The cases of legacy exam-session-statistics-handler-test (yki repo,
 * test/yki/job/scheduled_tasks_test.clj), with the same counts. A row persisted here stands for a
 * row that either backend wrote.
 */
@DataJpaTest
@ActiveProfiles("test-postgres")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ PostgresTestcontainerConfig.class, ExamSessionStatisticsService.class })
class ExamSessionStatisticsServiceTest {

  @Resource
  private ExamSessionStatisticsService examSessionStatisticsService;

  @Resource
  private ExamSessionStatisticsRepository examSessionStatisticsRepository;

  @Resource
  private TestEntityManager entityManager;

  private int personCount = 0;

  @Test
  public void testFirstRunCountsRegistrations() {
    final ExamSession session = persistSession(1);
    persistRegistration(session, RegistrationKind.ADMISSION, RegistrationState.SUBMITTED);
    persistRegistration(session, RegistrationKind.QUEUE, RegistrationState.STARTED);
    persistRegistration(session, RegistrationKind.QUEUE, RegistrationState.CANCELLED);
    // As legacy, only ADMISSION counts here, although later runs count POST_ADMISSION events.
    persistRegistration(session, RegistrationKind.POST_ADMISSION, RegistrationState.SUBMITTED);

    examSessionStatisticsService.updateStatistics(session.getId());

    final ExamSessionStatistics statistics = newest(session);
    assertEquals(1, statistics.getParticipants());
    assertEquals(1, statistics.getMaxParticipantCount());
    assertEquals(1, statistics.getQueue());
    assertEquals(1, statistics.getMaxQueueCount());
    assertNull(statistics.getLastProcessedEventId());
    assertNotNull(statistics.getCreatedAt());
  }

  @Test
  public void testAppliesNewEventsOnTopOfNewestRow() {
    final ExamSession session = persistSession(20);
    final Registration registration = persistRegistration(
      session,
      RegistrationKind.ADMISSION,
      RegistrationState.SUBMITTED
    );
    persistStatistics(session, 1, 1, 1, 1, null);

    persistEvent(registration, "CREATE", RegistrationKind.QUEUE, at(1));
    persistEvent(registration, "CREATE", RegistrationKind.QUEUE, at(2));
    persistEvent(registration, "LIFT_FROM_QUEUE", RegistrationKind.ADMISSION, at(3));
    final RegistrationChangeEvent payment = persistEvent(
      registration,
      "COMPLETE_PAYMENT",
      RegistrationKind.ADMISSION,
      at(4)
    );

    examSessionStatisticsService.updateStatistics(session.getId());

    final ExamSessionStatistics statistics = newest(session);
    assertEquals(2, statistics.getParticipants());
    assertEquals(2, statistics.getQueue());
    assertEquals(2, statistics.getMaxParticipantCount());
    assertEquals(3, statistics.getMaxQueueCount());
    assertEquals(at(3), statistics.getMaxParticipantsAt());
    assertEquals(at(2), statistics.getMaxQueueAt());
    assertEquals(payment.getId(), statistics.getLastProcessedEventId());
  }

  @Test
  public void testAppliesExpireAndCancel() {
    final ExamSession session = persistSession(20);
    final Registration registration = persistRegistration(
      session,
      RegistrationKind.ADMISSION,
      RegistrationState.SUBMITTED
    );
    final ExamSessionStatistics previous = persistStatistics(session, 2, 2, 2, 3, null);

    persistEvent(registration, "CREATE", RegistrationKind.ADMISSION, at(1));
    persistEvent(registration, "SUBMIT", RegistrationKind.ADMISSION, at(2));
    persistEvent(registration, "EXPIRE", RegistrationKind.ADMISSION, at(3));
    persistEvent(registration, "CANCEL", RegistrationKind.QUEUE, at(4));

    examSessionStatisticsService.updateStatistics(session.getId());

    final ExamSessionStatistics statistics = newest(session);
    assertEquals(2, statistics.getParticipants());
    assertEquals(1, statistics.getQueue());
    assertEquals(3, statistics.getMaxParticipantCount());
    assertEquals(3, statistics.getMaxQueueCount());
    assertEquals(at(1), statistics.getMaxParticipantsAt());
    assertEquals(previous.getMaxQueueAt(), statistics.getMaxQueueAt());
  }

  @Test
  public void testRelocationCountsIntoAndOutOfSession() {
    final ExamSession session = persistSession(20);
    final ExamSession otherSession = persistSession(20);
    final Registration registration = persistRegistration(
      session,
      RegistrationKind.ADMISSION,
      RegistrationState.SUBMITTED
    );
    persistStatistics(session, 2, 1, 3, 3, null);

    persistEvent(registration, "CREATE", RegistrationKind.ADMISSION, session.getId(), null, at(1));
    persistEvent(registration, "RELOCATE", RegistrationKind.ADMISSION, session.getId(), otherSession.getId(), at(2));
    final RegistrationChangeEvent relocationOut = persistEvent(
      registration,
      "RELOCATE",
      RegistrationKind.ADMISSION,
      otherSession.getId(),
      session.getId(),
      at(3)
    );
    // An event of the other session only.
    persistEvent(registration, "CREATE", RegistrationKind.ADMISSION, otherSession.getId(), null, at(4));

    examSessionStatisticsService.updateStatistics(session.getId());

    final ExamSessionStatistics statistics = newest(session);
    assertEquals(3, statistics.getParticipants());
    assertEquals(1, statistics.getQueue());
    assertEquals(4, statistics.getMaxParticipantCount());
    assertEquals(3, statistics.getMaxQueueCount());
    assertEquals(at(2), statistics.getMaxParticipantsAt());
    assertEquals(relocationOut.getId(), statistics.getLastProcessedEventId());
  }

  @Test
  public void testEqualCountKeepsEarlierTime() {
    final ExamSession session = persistSession(20);
    final Registration registration = persistRegistration(
      session,
      RegistrationKind.ADMISSION,
      RegistrationState.SUBMITTED
    );
    final ExamSessionStatistics previous = persistStatistics(session, 2, 0, 3, 0, null);

    persistEvent(registration, "CREATE", RegistrationKind.ADMISSION, at(1));

    examSessionStatisticsService.updateStatistics(session.getId());

    final ExamSessionStatistics statistics = newest(session);
    assertEquals(3, statistics.getParticipants());
    assertEquals(3, statistics.getMaxParticipantCount());
    assertEquals(previous.getMaxParticipantsAt(), statistics.getMaxParticipantsAt());
  }

  @Test
  public void testAddsNoRowWithoutNewEvents() {
    final ExamSession session = persistSession(20);
    final Registration registration = persistRegistration(
      session,
      RegistrationKind.ADMISSION,
      RegistrationState.SUBMITTED
    );
    final RegistrationChangeEvent created = persistEvent(registration, "CREATE", RegistrationKind.ADMISSION, at(1));
    final ExamSessionStatistics previous = persistStatistics(session, 1, 0, 1, 0, created.getId());

    examSessionStatisticsService.updateStatistics(session.getId());

    assertEquals(previous.getId(), newest(session).getId());
  }

  @Test
  public void testContinuesFromNewestRow() {
    final ExamSession session = persistSession(20);
    final Registration registration = persistRegistration(
      session,
      RegistrationKind.ADMISSION,
      RegistrationState.SUBMITTED
    );
    final RegistrationChangeEvent first = persistEvent(registration, "CREATE", RegistrationKind.ADMISSION, at(1));
    final RegistrationChangeEvent second = persistEvent(registration, "CREATE", RegistrationKind.ADMISSION, at(2));
    // Counts that cannot both be right, so that the result shows which row the run started from.
    persistStatistics(session, 5, 0, 5, 0, first.getId());
    persistStatistics(session, 10, 0, 10, 0, second.getId());
    final RegistrationChangeEvent third = persistEvent(registration, "CREATE", RegistrationKind.ADMISSION, at(3));

    examSessionStatisticsService.updateStatistics(session.getId());

    final ExamSessionStatistics statistics = newest(session);
    assertEquals(11, statistics.getParticipants());
    assertEquals(third.getId(), statistics.getLastProcessedEventId());
  }

  @Test
  public void testSkipsEventWithoutRule() {
    final ExamSession session = persistSession(20);
    final Registration registration = persistRegistration(
      session,
      RegistrationKind.ADMISSION,
      RegistrationState.SUBMITTED
    );
    persistStatistics(session, 0, 0, 0, 0, null);
    final RegistrationChangeEvent created = persistEvent(registration, "CREATE", RegistrationKind.ADMISSION, at(1));
    // Legacy has no rule for a queued registration that is relocated.
    persistEvent(registration, "RELOCATE", RegistrationKind.QUEUE, at(2));

    examSessionStatisticsService.updateStatistics(session.getId());

    final ExamSessionStatistics firstRun = newest(session);
    assertEquals(1, firstRun.getParticipants());
    assertEquals(created.getId(), firstRun.getLastProcessedEventId());

    // As legacy, the skipped event is read again, and the run adds a copy of the row.
    examSessionStatisticsService.updateStatistics(session.getId());

    final ExamSessionStatistics secondRun = newest(session);
    assertNotEquals(firstRun.getId(), secondRun.getId());
    assertEquals(1, secondRun.getParticipants());
    assertEquals(created.getId(), secondRun.getLastProcessedEventId());
  }

  private static LocalDateTime at(final int second) {
    return LocalDateTime.of(2026, 4, 1, 10, 0, second);
  }

  private ExamSession persistSession(final int maxParticipants) {
    final ExamDate date = Factory.examDate();
    entityManager.persist(date);

    final ExamSession session = Factory.examSession(date);
    session.setMaxParticipants(maxParticipants);
    entityManager.persist(session);
    entityManager.flush();

    return session;
  }

  /** Flushed one by one, because participant_limit_trigger decides on the registrations before it. */
  private Registration persistRegistration(
    final ExamSession session,
    final RegistrationKind kind,
    final RegistrationState state
  ) {
    final Person person = Factory.person();
    person.setOid("1.2.3.4." + (100 + personCount++));
    entityManager.persist(person);

    final Registration registration = Factory.registration(person);
    registration.setExamSession(session);
    registration.setKind(kind);
    registration.setState(state);
    entityManager.persist(registration);
    entityManager.flush();

    return registration;
  }

  private ExamSessionStatistics persistStatistics(
    final ExamSession session,
    final int participants,
    final int queue,
    final int maxParticipantCount,
    final int maxQueueCount,
    final Long lastProcessedEventId
  ) {
    final ExamSessionStatistics statistics = Factory.examSessionStatistics(session);
    statistics.setParticipants(participants);
    statistics.setQueue(queue);
    statistics.setMaxParticipantCount(maxParticipantCount);
    statistics.setMaxQueueCount(maxQueueCount);
    statistics.setLastProcessedEventId(lastProcessedEventId);
    entityManager.persist(statistics);
    entityManager.flush();

    return statistics;
  }

  private RegistrationChangeEvent persistEvent(
    final Registration registration,
    final String event,
    final RegistrationKind kind,
    final LocalDateTime createdAt
  ) {
    return persistEvent(registration, event, kind, registration.getExamSession().getId(), null, createdAt);
  }

  private RegistrationChangeEvent persistEvent(
    final Registration registration,
    final String event,
    final RegistrationKind kind,
    final long examSessionId,
    final Long originalExamSessionId,
    final LocalDateTime createdAt
  ) {
    final RegistrationChangeEvent changeEvent = Factory.registrationChangeEvent(registration);
    changeEvent.setEvent(event);
    changeEvent.setRegistrationKind(kind);
    changeEvent.setExamSessionId(examSessionId);
    changeEvent.setOriginalExamSessionId(originalExamSessionId);
    changeEvent.setCreatedAt(createdAt);
    entityManager.persist(changeEvent);
    entityManager.flush();

    return changeEvent;
  }

  /** Read from the database, not from the persistence context. */
  private ExamSessionStatistics newest(final ExamSession session) {
    entityManager.flush();
    entityManager.clear();
    return examSessionStatisticsRepository.findFirstByExamSessionIdOrderByIdDesc(session.getId()).orElseThrow();
  }
}
