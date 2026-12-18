package fi.oph.yki.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fi.oph.yki.Factory;
import fi.oph.yki.PostgresTestcontainerConfig;
import fi.oph.yki.model.ExamDate;
import fi.oph.yki.model.ExamSession;
import fi.oph.yki.model.Person;
import fi.oph.yki.model.Registration;
import fi.oph.yki.model.type.PartialExamType;
import fi.oph.yki.model.type.RegistrationKind;
import fi.oph.yki.model.type.RegistrationState;
import jakarta.annotation.Resource;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Only registrations with an identity are made by this backend, so only those are expired here.
 *
 * <p>Times are set in the database relative to its own clock, since the queries compare to it.
 * The seed data may have registrations that expire too, so the assertions only look at the
 * registrations made here.
 */
@DataJpaTest
@ActiveProfiles("test-postgres")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestcontainerConfig.class)
class RegistrationExpiryRepositoryTest {

  @Resource
  private RegistrationRepository registrationRepository;

  @Resource
  private TestEntityManager entityManager;

  @Resource
  private JdbcTemplate jdbcTemplate;

  private int personCount = 0;

  @Test
  public void testExpireNotSubmittedExpiresStartedRegistrationByExpiresAt() {
    final ExamSession session = persistSession(LocalDate.now().plusMonths(2), 20);
    final Registration old = persistStarted(session);
    final Registration recent = persistStarted(session);
    setTimestamp(old, "expires_at", "- interval '1 minute'");
    setTimestamp(recent, "expires_at", "+ interval '1 minute'");

    final List<Long> expired = registrationRepository.expireNotSubmitted();

    assertTrue(expired.contains(old.getId()));
    assertFalse(expired.contains(recent.getId()));
    assertEquals("EXPIRED_NOT_SUBMITTED", stateOf(old));
    assertEquals("STARTED", stateOf(recent));
  }

  @Test
  public void testExpireNotSubmittedLeavesLegacyRegistrationToLegacy() {
    final ExamSession session = persistSession(LocalDate.now().plusMonths(2), 20);
    final Registration legacy = persistLegacy(
      Factory.registration(persistPerson()),
      session,
      RegistrationState.STARTED
    );
    setTimestamp(legacy, "started_at", "- interval '31 minutes'");
    setTimestamp(legacy, "expires_at", "- interval '1 minute'");

    final List<Long> expired = registrationRepository.expireNotSubmitted();

    assertFalse(expired.contains(legacy.getId()));
    assertEquals("STARTED", stateOf(legacy));
  }

  @Test
  public void testExpireNotSubmittedWritesChangeEvent() {
    final ExamSession session = persistSession(LocalDate.now().plusMonths(2), 20);
    final Registration old = persistStarted(session);
    setTimestamp(old, "expires_at", "- interval '1 minute'");

    registrationRepository.expireNotSubmitted();

    assertEquals(
      List.of(List.of("EXPIRE", "EXPIRED_NOT_SUBMITTED", "ADMISSION", "AUTOMATION", String.valueOf(session.getId()))),
      changeEventsOf(old)
    );
  }

  @Test
  public void testExpireNotPaidExpiresSubmittedAdmissionPastExpiresAt() {
    final ExamSession session = persistSession(LocalDate.now().plusMonths(2), 20);
    final Registration unpaid = persistAdmission(session, RegistrationState.SUBMITTED);
    final Registration stillTime = persistAdmission(session, RegistrationState.SUBMITTED);
    final Registration noExpiresAt = persistAdmission(session, RegistrationState.SUBMITTED);
    final Registration paid = persistAdmission(session, RegistrationState.COMPLETED);
    setTimestamp(unpaid, "expires_at", "- interval '1 minute'");
    setTimestamp(stillTime, "expires_at", "+ interval '1 minute'");
    setTimestamp(paid, "expires_at", "- interval '1 minute'");

    final List<Long> expired = registrationRepository.expireNotPaid();

    assertTrue(expired.contains(unpaid.getId()));
    assertFalse(expired.contains(stillTime.getId()));
    assertFalse(expired.contains(noExpiresAt.getId()));
    assertFalse(expired.contains(paid.getId()));
    assertEquals("EXPIRED_NOT_PAID", stateOf(unpaid));
    assertEquals("SUBMITTED", stateOf(stillTime));
    assertEquals("SUBMITTED", stateOf(noExpiresAt));
    assertEquals("COMPLETED", stateOf(paid));
    assertEquals(
      List.of(List.of("EXPIRE", "EXPIRED_NOT_PAID", "ADMISSION", "AUTOMATION", String.valueOf(session.getId()))),
      changeEventsOf(unpaid)
    );
  }

  @Test
  public void testExpireNotPaidLeavesLegacyRegistrationToLegacy() {
    final ExamSession session = persistSession(LocalDate.now().plusMonths(2), 20);
    final Registration legacy = persistLegacy(
      Factory.registration(persistPerson()),
      session,
      RegistrationState.SUBMITTED
    );
    setTimestamp(legacy, "started_at", "- interval '1 day'");
    setTimestamp(legacy, "expires_at", "- interval '1 minute'");

    final List<Long> expired = registrationRepository.expireNotPaid();

    assertFalse(expired.contains(legacy.getId()));
    assertEquals("SUBMITTED", stateOf(legacy));
  }

  @Test
  public void testExpireNotPaidDoesNotExpireQueuedRegistration() {
    final ExamSession session = persistSession(LocalDate.now().plusMonths(2), 1);
    persistAdmission(session, RegistrationState.COMPLETED);
    final Registration queued = persistQueued(session);
    setTimestamp(queued, "expires_at", "- interval '1 minute'");

    final List<Long> expired = registrationRepository.expireNotPaid();

    assertFalse(expired.contains(queued.getId()));
    assertEquals("SUBMITTED", stateOf(queued));
  }

  @Test
  public void testExpireQueueExpiresQueuedRegistrationWithinOneWeekOfExamDate() {
    final ExamSession soon = persistSession(LocalDate.now().plusDays(6), 1);
    persistAdmission(soon, RegistrationState.COMPLETED);
    final Registration queuedSoon = persistQueued(soon);
    final ExamSession later = persistSession(LocalDate.now().plusDays(8), 1);
    persistAdmission(later, RegistrationState.COMPLETED);
    final Registration queuedLater = persistQueued(later);

    final List<Long> expired = registrationRepository.expireQueue();

    assertTrue(expired.contains(queuedSoon.getId()));
    assertFalse(expired.contains(queuedLater.getId()));
    assertEquals("EXPIRED_QUEUE", stateOf(queuedSoon));
    assertEquals("SUBMITTED", stateOf(queuedLater));
    assertEquals(
      List.of(List.of("EXPIRE", "EXPIRED_QUEUE", "QUEUE", "AUTOMATION", String.valueOf(soon.getId()))),
      changeEventsOf(queuedSoon)
    );
  }

  @Test
  public void testExpireQueueLeavesLegacyRegistrationToLegacy() {
    final ExamSession soon = persistSession(LocalDate.now().plusDays(6), 1);
    persistAdmission(soon, RegistrationState.COMPLETED);
    final Registration legacy = persistLegacy(
      Factory.queuedRegistration(persistPerson(), PartialExamType.ALL_PARTS),
      soon,
      RegistrationState.SUBMITTED
    );

    final List<Long> expired = registrationRepository.expireQueue();

    assertFalse(expired.contains(legacy.getId()));
    assertEquals("SUBMITTED", stateOf(legacy));
  }

  @Test
  public void testExpireQueueDoesNotExpireAdmissionWithinOneWeekOfExamDate() {
    final ExamSession soon = persistSession(LocalDate.now().plusDays(6), 20);
    final Registration admission = persistAdmission(soon, RegistrationState.SUBMITTED);
    setTimestamp(admission, "expires_at", "+ interval '1 day'");

    final List<Long> expired = registrationRepository.expireQueue();

    assertFalse(expired.contains(admission.getId()));
    assertEquals("SUBMITTED", stateOf(admission));
  }

  private ExamSession persistSession(final LocalDate examDay, final int maxParticipants) {
    final ExamDate examDate = Factory.examDate();
    examDate.setExamDate(examDay);
    entityManager.persist(examDate);

    final ExamSession session = Factory.examSession(examDate);
    session.setMaxParticipants(maxParticipants);
    entityManager.persist(session);

    return session;
  }

  private Registration persistStarted(final ExamSession session) {
    return persistAdmission(session, RegistrationState.STARTED);
  }

  /** Made by this backend, which always sets the identity. */
  private Registration persistAdmission(final ExamSession session, final RegistrationState state) {
    final Registration registration = Factory.registration(persistPerson());
    registration.setIdentity(entityManager.persist(Factory.identity()));

    return persistLegacy(registration, session, state);
  }

  /** participant_limit_trigger only accepts this once the session is full. */
  private Registration persistQueued(final ExamSession session) {
    final Registration registration = Factory.queuedRegistration(persistPerson(), PartialExamType.ALL_PARTS);
    registration.setIdentity(entityManager.persist(Factory.identity()));
    persistLegacy(registration, session, RegistrationState.SUBMITTED);

    assertEquals(RegistrationKind.QUEUE, registration.getKind());
    return registration;
  }

  /** Without an identity, as the legacy backend makes them. */
  private Registration persistLegacy(
    final Registration registration,
    final ExamSession session,
    final RegistrationState state
  ) {
    registration.setExamSession(session);
    registration.setState(state);
    entityManager.persist(registration);
    entityManager.flush();

    return registration;
  }

  private Person persistPerson() {
    final Person person = Factory.person();
    person.setOid("1.2.3.4.200." + personCount++);
    entityManager.persist(person);

    return person;
  }

  private void setTimestamp(final Registration registration, final String column, final String offset) {
    jdbcTemplate.update(
      "UPDATE registration SET " + column + " = current_timestamp " + offset + " WHERE id = ?",
      registration.getId()
    );
  }

  private String stateOf(final Registration registration) {
    return jdbcTemplate.queryForObject(
      "SELECT state::text FROM registration WHERE id = ?",
      String.class,
      registration.getId()
    );
  }

  private List<List<String>> changeEventsOf(final Registration registration) {
    return jdbcTemplate.query(
      "SELECT event, registration_state::text, registration_kind::text, author_type, exam_session_id::text" +
      " FROM registration_change_event WHERE registration_id = ? ORDER BY id",
      (rs, i) -> List.of(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)),
      registration.getId()
    );
  }
}
