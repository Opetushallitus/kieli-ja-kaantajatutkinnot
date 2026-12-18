package fi.oph.yki.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import fi.oph.yki.Factory;
import fi.oph.yki.PostgresTestcontainerConfig;
import fi.oph.yki.model.ExamDate;
import fi.oph.yki.model.ExamSession;
import fi.oph.yki.model.FreeRegistration;
import fi.oph.yki.model.Identity;
import fi.oph.yki.model.Organizer;
import fi.oph.yki.model.Participant;
import fi.oph.yki.model.Person;
import fi.oph.yki.model.Registration;
import fi.oph.yki.model.type.RegistrationState;
import fi.oph.yki.repository.AbandonedRegistrationCleanupRepository;
import fi.oph.yki.repository.RegistrationRepository;
import jakarta.annotation.Resource;
import jakarta.persistence.EntityManager;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@DataJpaTest
@ActiveProfiles("test-postgres")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(
  {
    PostgresTestcontainerConfig.class,
    AbandonedRegistrationCleanupRepository.class,
    AbandonedRegistrationCleanupService.class,
  }
)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AbandonedRegistrationCleanupServiceIntegrationTest {

  private static final LocalDate TODAY = LocalDate.of(2026, 12, 18);

  @Resource
  private AbandonedRegistrationCleanupService service;

  @Resource
  private AbandonedRegistrationCleanupRepository cleanupRepository;

  @Resource
  private RegistrationRepository registrationRepository;

  @Resource
  private EntityManager em;

  @Resource
  private JdbcTemplate jdbc;

  @Resource
  private PlatformTransactionManager transactionManager;

  private ExamDate date;
  private ExamSession session;
  private Person person;
  private Participant participant;
  private Organizer organizer;
  private final List<Long> identities = new ArrayList<>();

  @BeforeEach
  void setUp() {
    tx(() -> {
      date = Factory.examDate();
      date.setExamDate(TODAY.minusMonths(2));
      em.persist(date);
      organizer = Factory.organizer();
      organizer.setOid("cleanup-" + UUID.randomUUID());
      em.persist(organizer);
      session = Factory.examSession(date);
      session.setOrganizer(organizer);
      session.setMaxParticipants(1000);
      em.persist(session);
      person = Factory.person();
      person.setOid("cleanup-" + UUID.randomUUID());
      em.persist(person);
      participant = Factory.participant(UUID.randomUUID() + "@example.com");
      em.persist(participant);
      return null;
    });
  }

  @AfterEach
  void tearDown() {
    // Test-only tables exercise deployments with extra dependencies and rollback on a new FK.
    for (final String table : List.of(
      "cleanup_unknown_reference",
      "free_attachment",
      "free_comment",
      "free_supplement_req"
    )) {
      jdbc.execute("DROP TABLE IF EXISTS " + table);
    }
    for (final String table : List.of(
      "registration_login_link",
      "registration_payment_link",
      "login_link",
      "registration_change_event",
      "exam_session_ticket",
      "free_registration",
      "registration_payment",
      "exam_payment_new",
      "payment",
      "registration_evaluation",
      "quarantine_review"
    )) {
      jdbc.update(
        "DELETE FROM " + table + " WHERE registration_id IN (SELECT id FROM registration WHERE exam_session_id = ?)",
        session.getId()
      );
    }
    jdbc.update("DELETE FROM exam_session_ticket WHERE exam_session_id = ?", session.getId());
    jdbc.update("DELETE FROM registration WHERE exam_session_id = ?", session.getId());
    for (final long id : identities) {
      jdbc.update("DELETE FROM identity WHERE id = ?", id);
    }
    jdbc.update("DELETE FROM exam_session_statistics WHERE exam_session_id = ?", session.getId());
    jdbc.update("DELETE FROM exam_session WHERE id = ?", session.getId());
    jdbc.update("DELETE FROM organizer WHERE id = ?", organizer.getId());
    jdbc.update("DELETE FROM exam_date WHERE id = ?", date.getId());
    jdbc.update("DELETE FROM person WHERE oid = ?", person.getOid());
    jdbc.update("DELETE FROM participant WHERE id = ?", participant.getId());
  }

  @ParameterizedTest
  @CsvSource(
    {
      "2026-10-18,2026-12-17,false",
      "2026-10-18,2026-12-18,true",
      "2026-10-18,2026-12-19,true",
      "2026-12-31,2027-02-27,false",
      "2026-12-31,2027-02-28,true",
      "2023-12-31,2024-02-28,false",
      "2023-12-31,2024-02-29,true",
      "2026-07-31,2026-09-30,true",
      "2026-10-19,2026-12-18,false",
    }
  )
  void usesExamDatePlusTwoCalendarMonths(final LocalDate examDate, final LocalDate today, final boolean eligible) {
    jdbc.update("UPDATE exam_date SET exam_date = ? WHERE id = ?", examDate, date.getId());
    final long identity = identity();
    final long registration = registration(identity);
    final var result = service.cleanupBatch(today, 0);
    assertEquals(eligible ? 1 : 0, result.registrations());
    assertEquals(!eligible, exists("registration", registration));
    assertEquals(!eligible, exists("identity", identity));
  }

  @ParameterizedTest
  @EnumSource(value = RegistrationState.class, names = "STARTED", mode = EnumSource.Mode.EXCLUDE)
  void preservesEveryOtherState(final RegistrationState state) {
    final long id = registration(identity());
    jdbc.update("UPDATE registration SET state = ?::registration_state WHERE id = ?", state.name(), id);
    assertEquals(0, service.cleanupBatch(TODAY, 0).registrations());
    assertTrue(exists("registration", id));
  }

  @ParameterizedTest
  @ValueSource(strings = { "{}", "null", "{\"email\":\"test@example.com\"}", "{\"first_name\":\"Test\"}" })
  void preservesEveryNonSqlNullForm(final String form) {
    final long id = registration(identity());
    jdbc.update("UPDATE registration SET form = ?::jsonb WHERE id = ?", form, id);
    assertEquals(0, service.cleanupBatch(TODAY, 0).registrations());
    assertTrue(exists("registration", id));
  }

  @Test
  void deletesAdmissionAndQueueAttemptsIncludingLegacyWithoutIdentity() {
    final long admission = registration(null);
    final long queue = registration(identity());
    jdbc.update("UPDATE registration SET kind = 'QUEUE' WHERE id = ?", queue);
    final var result = service.cleanupBatch(TODAY, 0);
    assertEquals(2, result.registrations());
    assertEquals(1, result.identities());
    assertFalse(exists("registration", admission));
    assertFalse(exists("registration", queue));
    assertTrue(exists("participant", participant.getId()));
    assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM person WHERE oid = ?", Integer.class, person.getOid()));
    assertEquals(0, service.cleanupBatch(TODAY, 0).inspected());
  }

  @Test
  void removesOnlyDependentDataAndPreservesCompletedStatistics() {
    final long identity = identity();
    final long abandoned = registration(identity);
    final long completed = registration(identity);
    jdbc.update("UPDATE registration SET state = 'COMPLETED' WHERE id = ?", completed);
    loginLink(abandoned, identity);
    loginLink(completed, identity);
    jdbc.update(
      "INSERT INTO registration_payment_link(code, identity_id, registration_id) VALUES (?, ?, ?)",
      UUID.randomUUID().toString(),
      identity,
      abandoned
    );
    jdbc.update(
      "INSERT INTO login_link(code, participant_id, registration_id, type, expired_link_redirect, success_redirect, expires_at) VALUES (?, ?, ?, 'REGISTRATION', '/', '/', now())",
      UUID.randomUUID().toString(),
      participant.getId(),
      abandoned
    );
    jdbc.update(
      "INSERT INTO exam_session_ticket(exam_date_id, exam_session_id, type, registration_id) VALUES (?, ?, 'ALL_PARTS', ?)",
      date.getId(),
      session.getId(),
      abandoned
    );
    event(abandoned, "INIT", "STARTED");
    freeRegistration(abandoned);
    tx(() -> {
      em.persist(Factory.examSessionStatistics(session));
      return null;
    });
    final var statisticsBefore = registrationRepository.findStatisticsRows(
      TODAY.minusYears(1),
      TODAY,
      List.of("fin"),
      List.of("PERUS"),
      null,
      null
    );
    assertFalse(statisticsBefore.isEmpty());
    final var result = service.cleanupBatch(TODAY, 0);
    assertEquals(1, result.registrations());
    assertEquals(2, result.loginLinks());
    assertEquals(1, result.paymentLinks());
    assertEquals(1, result.freeRegistrations());
    assertEquals(1, result.changeEvents());
    assertEquals(1, result.releasedTickets());
    assertEquals(1, result.retainedIdentities());
    assertEquals(0, result.identities());
    assertTrue(exists("registration", completed));
    assertEquals(
      1,
      jdbc.queryForObject(
        "SELECT count(*) FROM registration_login_link WHERE registration_id = ?",
        Integer.class,
        completed
      )
    );
    assertEquals(
      1,
      jdbc.queryForObject(
        "SELECT count(*) FROM exam_session_ticket WHERE exam_session_id = ? AND registration_id IS NULL",
        Integer.class,
        session.getId()
      )
    );
    final var statisticsAfter = registrationRepository.findStatisticsRows(
      TODAY.minusYears(1),
      TODAY,
      List.of("fin"),
      List.of("PERUS"),
      null,
      null
    );
    assertEquals(statisticsBefore.getFirst().getRegisteredCount(), statisticsAfter.getFirst().getRegisteredCount());
    assertEquals(statisticsBefore.getFirst().getPeakParticipants(), statisticsAfter.getFirst().getPeakParticipants());
  }

  @ParameterizedTest
  @ValueSource(strings = { "registration_login_link", "registration_payment_link" })
  void preservesIdentityReferencedByAnotherRegistrationsLink(final String table) {
    final long identity = identity();
    registration(identity);
    final long retained = registration(null);
    jdbc.update("UPDATE registration SET state = 'SUBMITTED' WHERE id = ?", retained);
    if (table.equals("registration_login_link")) {
      loginLink(retained, identity);
    } else {
      jdbc.update(
        "INSERT INTO registration_payment_link(code, identity_id, registration_id) VALUES (?, ?, ?)",
        UUID.randomUUID().toString(),
        identity,
        retained
      );
    }
    assertEquals(1, service.cleanupBatch(TODAY, 0).retainedIdentities());
    assertTrue(exists("identity", identity));
  }

  @Test
  void deletesSharedIdentityAfterLastEligibleRegistrationAndLeavesUnrelatedOrphan() {
    final long shared = identity();
    final long orphan = identity();
    registration(shared);
    registration(shared);
    final var result = service.cleanupBatch(TODAY, 0);
    assertEquals(2, result.registrations());
    assertEquals(1, result.identities());
    assertTrue(exists("identity", orphan));
  }

  @ParameterizedTest
  @ValueSource(
    strings = { "payment", "exam_payment_new", "registration_payment", "evaluation", "history", "transfer", "review" }
  )
  void skipsInconsistentRegistrationAndContinues(final String dependency) {
    final long identity = identity();
    final long id = registration(identity);
    loginLink(id, identity);
    switch (dependency) {
      case "payment" -> jdbc.update(
        "INSERT INTO payment(state, registration_id, amount, lang, order_number) VALUES ('PAID', ?, 100, 'fi', 'order')",
        id
      );
      case "exam_payment_new" -> jdbc.update(
        "INSERT INTO exam_payment_new(state, registration_id, amount, reference, transaction_id, href) VALUES ('PAID', ?, 100, 'ref', 'txn', 'url')",
        id
      );
      case "registration_payment" -> jdbc.update(
        "INSERT INTO registration_payment(registration_id, amount) VALUES (?, 100)",
        id
      );
      case "evaluation" -> jdbc.update(
        "INSERT INTO registration_evaluation(registration_id, state) VALUES (?, 'EVALUATION_PENDING')",
        id
      );
      case "history" -> event(id, "SUBMIT", "SUBMITTED");
      case "transfer" -> jdbc.update("UPDATE registration SET is_transfered = true WHERE id = ?", id);
      case "review" -> jdbc.update("UPDATE registration SET reviewed = now() WHERE id = ?", id);
      default -> fail("Unknown dependency");
    }
    final long removable = registration(identity());
    final var result = service.cleanupBatch(TODAY, 0);
    assertEquals(1, result.skipped());
    assertEquals(1, result.registrations());
    assertTrue(exists("registration", id));
    assertTrue(exists("identity", identity));
    assertFalse(exists("registration", removable));
    assertEquals(
      1,
      jdbc.queryForObject("SELECT count(*) FROM registration_login_link WHERE registration_id = ?", Integer.class, id)
    );
  }

  @ParameterizedTest
  @ValueSource(strings = { "free_attachment", "free_comment", "free_supplement_req" })
  void preservesFreeApplicationsWithSupportingDataWhenTableExists(final String table) {
    final long registration = registration(identity());
    final long free = freeRegistration(registration);
    jdbc.execute(
      "CREATE TABLE " + table + " (free_registration_id bigint REFERENCES free_registration(free_registration_id))"
    );
    jdbc.update("INSERT INTO " + table + " VALUES (?)", free);
    assertEquals(1, service.cleanupBatch(TODAY, 0).skipped());
    assertTrue(exists("registration", registration));
  }

  @Test
  void rollsBackDependentDeletesOnUnexpectedForeignKey() {
    final long identity = identity();
    final long registration = registration(identity);
    loginLink(registration, identity);
    final long free = freeRegistration(registration);
    jdbc.execute("CREATE TABLE cleanup_unknown_reference (registration_id bigint REFERENCES registration(id))");
    jdbc.update("INSERT INTO cleanup_unknown_reference VALUES (?)", registration);
    final RuntimeException exception = assertThrows(RuntimeException.class, () -> service.cleanupBatch(TODAY, 0));
    final SQLException sqlException = assertInstanceOf(
      SQLException.class,
      NestedExceptionUtils.getMostSpecificCause(exception)
    );
    assertEquals("23503", sqlException.getSQLState());
    assertTrue(sqlException.getMessage().contains("cleanup_unknown_reference_registration_id_fkey"));
    assertTrue(exists("registration", registration));
    assertTrue(exists("identity", identity));
    assertEquals(
      1,
      jdbc.queryForObject("SELECT count(*) FROM free_registration WHERE free_registration_id = ?", Integer.class, free)
    );
    assertEquals(
      1,
      jdbc.queryForObject(
        "SELECT count(*) FROM registration_login_link WHERE registration_id = ?",
        Integer.class,
        registration
      )
    );
  }

  @Test
  void batchesAdvancePastInconsistentRowsWithoutStarvingLaterRows() {
    for (int i = 0; i < AbandonedRegistrationCleanupService.BATCH_SIZE; i++) {
      final long id = registration(null);
      event(id, "SUBMIT", "SUBMITTED");
    }
    final long removable = registration(identity());
    final var first = service.cleanupBatch(TODAY, 0);
    assertEquals(AbandonedRegistrationCleanupService.BATCH_SIZE, first.skipped());
    final var second = service.cleanupBatch(TODAY, first.lastId());
    assertEquals(1, second.registrations());
    assertFalse(exists("registration", removable));
    assertEquals(0, service.cleanupBatch(TODAY, second.lastId()).inspected());
  }

  @Test
  void skipsConcurrentSubmissionAndRechecksOnNextRun() throws Exception {
    final long id = registration(identity());
    final CountDownLatch locked = new CountDownLatch(1);
    final CountDownLatch release = new CountDownLatch(1);
    try (final var executor = Executors.newSingleThreadExecutor()) {
      final var update = executor.submit(() ->
        tx(() -> {
          jdbc.update("UPDATE registration SET state = 'SUBMITTED', form = '{}'::jsonb WHERE id = ?", id);
          locked.countDown();
          await(release);
          return null;
        })
      );
      try {
        assertTrue(locked.await(10, TimeUnit.SECONDS));
        assertEquals(0, service.cleanupBatch(TODAY, 0).inspected());
      } finally {
        release.countDown();
      }
      update.get(10, TimeUnit.SECONDS);
    }
    assertEquals(0, service.cleanupBatch(TODAY, 0).inspected());
    assertTrue(exists("registration", id));
  }

  @Test
  void preventsConcurrentEducationWriteFromCreatingOrphan() throws Exception {
    final long id = registration(null);
    final CountDownLatch attempted = new CountDownLatch(1);
    try (final var executor = Executors.newSingleThreadExecutor()) {
      final var insert = tx(() -> {
        cleanupRepository.lockCandidates(TODAY, 0, 100);
        final var pending = executor.submit(() -> {
          attempted.countDown();
          return freeRegistration(id);
        });
        await(attempted);
        cleanupRepository.deleteRegistrations(List.of(id));
        return pending;
      });
      final var exception = assertThrows(
        java.util.concurrent.ExecutionException.class,
        () -> insert.get(10, TimeUnit.SECONDS)
      );
      final SQLException sqlException = assertInstanceOf(
        SQLException.class,
        NestedExceptionUtils.getMostSpecificCause(exception)
      );
      assertEquals("23503", sqlException.getSQLState());
      assertTrue(sqlException.getMessage().contains("fk_free_registration_registration"));
    }
    assertEquals(
      0,
      jdbc.queryForObject("SELECT count(*) FROM free_registration WHERE registration_id = ?", Integer.class, id)
    );
  }

  private long identity() {
    final long id = tx(() -> {
      final Identity identity = Factory.identity();
      identity.setPerson(person);
      em.persist(identity);
      return identity.getId();
    });
    identities.add(id);
    return id;
  }

  private long registration(final Long identity) {
    return tx(() -> {
      final Registration registration = Factory.registration(person);
      registration.setState(RegistrationState.STARTED);
      registration.setExamSession(session);
      registration.setParticipant(participant);
      if (identity != null) {
        registration.setIdentity(em.getReference(Identity.class, identity));
      }
      em.persist(registration);
      return registration.getId();
    });
  }

  private long freeRegistration(final long id) {
    return tx(() -> {
      final FreeRegistration free = Factory.freeRegistration(em.getReference(Registration.class, id));
      em.persist(free);
      return free.getId();
    });
  }

  private void loginLink(final long registration, final long identity) {
    jdbc.update(
      "INSERT INTO registration_login_link(code, email, identity_id, registration_id, expires_at) VALUES (?, 'test@example.com', ?, ?, now())",
      UUID.randomUUID().toString(),
      identity,
      registration
    );
  }

  private void event(final long registration, final String event, final String state) {
    jdbc.update(
      "INSERT INTO registration_change_event(event, registration_id, exam_session_id, registration_state, registration_kind, author_type) VALUES (?, ?, ?, ?::registration_state, 'ADMISSION', 'AUTOMATION')",
      event,
      registration,
      session.getId(),
      state
    );
  }

  private boolean exists(final String table, final long id) {
    return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE id = ?", Integer.class, id) > 0;
  }

  private <T> T tx(final Supplier<T> action) {
    return new TransactionTemplate(transactionManager).execute(status -> action.get());
  }

  private static void await(final CountDownLatch latch) {
    try {
      if (!latch.await(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("Timed out waiting for concurrent transaction");
      }
    } catch (final InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }
}
