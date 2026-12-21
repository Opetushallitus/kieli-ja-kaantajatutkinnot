package fi.oph.yki.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;

import fi.oph.yki.Factory;
import fi.oph.yki.PostgresTestcontainerConfig;
import fi.oph.yki.model.ExamDate;
import fi.oph.yki.model.ExamSession;
import fi.oph.yki.model.FreeRegistration;
import fi.oph.yki.model.Identity;
import fi.oph.yki.model.Organizer;
import fi.oph.yki.model.Participant;
import fi.oph.yki.model.Person;
import fi.oph.yki.model.Quarantine;
import fi.oph.yki.model.Registration;
import fi.oph.yki.model.type.RegistrationState;
import fi.oph.yki.repository.AbandonedRegistrationCleanupRepository;
import fi.oph.yki.repository.RegistrationChangeEventRepository;
import fi.oph.yki.repository.RegistrationRepository;
import jakarta.annotation.Resource;
import jakarta.persistence.EntityManager;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import javax.xml.parsers.DocumentBuilderFactory;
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
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.w3c.dom.Element;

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

  @MockitoSpyBean
  private AbandonedRegistrationCleanupRepository cleanupRepository;

  @Resource
  private RegistrationChangeEventRepository changeEventRepository;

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
  private Long quarantineId;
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
    for (final String table : List.of("free_attachment", "free_comment", "free_supplement_req")) {
      jdbc.execute("DROP TABLE IF EXISTS " + table);
    }
    jdbc.execute("ALTER TABLE exam_session_statistics DROP CONSTRAINT IF EXISTS cleanup_statistics_event_fk");
    jdbc.execute(
      "ALTER TABLE registration_change_event DROP CONSTRAINT IF EXISTS fk_registration_change_event_registration"
    );
    jdbc.execute(
      "ALTER TABLE registration_change_event DROP CONSTRAINT IF EXISTS registration_change_event_registration_id_fkey"
    );
    jdbc.update("DELETE FROM registration_change_event WHERE exam_session_id = ?", session.getId());
    // Test-only references verify rollback when an unexpected deployed constraint blocks deletion.
    for (final String table : List.of("cleanup_unknown_reference", "cleanup_unknown_identity_reference")) {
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
    if (quarantineId != null) {
      jdbc.update("DELETE FROM quarantine WHERE id = ?", quarantineId);
    }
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
  void preservesReferencedRegistrationsAndCompletedStatistics() {
    final long identity = identity();
    final long referenced = registration(identity);
    jdbc.update("UPDATE registration SET state = 'SUBMITTED' WHERE id = ?", referenced);
    final long completed = registration(identity);
    final long removable = registration(identity);
    jdbc.update("UPDATE registration SET state = 'COMPLETED' WHERE id = ?", completed);
    loginLink(referenced, identity);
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
    assertEquals(1, result.retainedIdentities());
    assertEquals(0, result.identities());
    assertTrue(exists("registration", completed));
    assertTrue(exists("registration", referenced));
    assertFalse(exists("registration", removable));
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
    assertEquals(statisticsBefore.getFirst().getPeakQueue(), statisticsAfter.getFirst().getPeakQueue());
    assertEquals(statisticsBefore.getFirst().getFilledAt(), statisticsAfter.getFirst().getFilledAt());
    assertEquals(statisticsBefore.getFirst().getQueuePeakAt(), statisticsAfter.getFirst().getQueuePeakAt());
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
  @ValueSource(strings = { "registration_login_link", "login_link", "free_registration" })
  void deletesRegistrationsAndTheirPreSubmissionReferences(final String table) {
    final long identity = identity();
    final long id = registration(identity);
    addDependency(table, id, identity);
    final var before = dependentRows(table, id);
    assertEquals(1, before.size());
    final long removable = registration(identity());
    final var result = service.cleanupBatch(TODAY, 0);
    assertEquals(2, result.inspected());
    assertEquals(2, result.registrations());
    assertFalse(exists("registration", id));
    assertFalse(exists("identity", identity));
    assertFalse(exists("registration", removable));
    assertTrue(dependentRows(table, id).isEmpty());
  }

  @ParameterizedTest
  @ValueSource(
    strings = {
      "registration_payment_link",
      "exam_session_ticket",
      "payment",
      "exam_payment_new",
      "registration_payment",
      "registration_evaluation",
      "quarantine_review",
    }
  )
  void rollsBackWholeBatchForOtherRegistrationReferences(final String table) {
    final long removableIdentity = identity();
    final long removable = registration(removableIdentity);
    final long identity = identity();
    final long referenced = registration(identity);
    addDependency(table, referenced, identity);
    final var before = dependentRows(table, referenced);
    loginLink(removable, removableIdentity);
    freeRegistration(removable);
    final var linksBefore = dependentRows("registration_login_link", removable);
    final var educationBefore = dependentRows("free_registration", removable);
    assertEquals(List.of(removable, referenced), tx(() -> cleanupRepository.findCandidateIds(TODAY, 0, 100)));

    final RuntimeException exception = assertThrows(RuntimeException.class, () -> service.cleanupBatch(TODAY, 0));
    final SQLException sqlException = assertInstanceOf(
      SQLException.class,
      NestedExceptionUtils.getMostSpecificCause(exception)
    );
    assertEquals("23503", sqlException.getSQLState());
    assertTrue(exists("registration", removable));
    assertTrue(exists("registration", referenced));
    assertTrue(exists("identity", removableIdentity));
    assertTrue(exists("identity", identity));
    assertEquals(before, dependentRows(table, referenced));
    assertEquals(linksBefore, dependentRows("registration_login_link", removable));
    assertEquals(educationBefore, dependentRows("free_registration", removable));
  }

  @Test
  void deletesSoftDeletedDraftLinks() {
    final long identity = identity();
    final long id = registration(identity);
    loginLink(id, identity);
    jdbc.update("UPDATE registration_login_link SET deleted_at = now() WHERE registration_id = ?", id);
    assertEquals(1, service.cleanupBatch(TODAY, 0).registrations());
    assertTrue(dependentRows("registration_login_link", id).isEmpty());
    assertFalse(exists("registration", id));
    assertFalse(exists("identity", identity));
  }

  @ParameterizedTest
  @ValueSource(strings = { "is_transfered", "original_exam_session_id", "quarantine_id", "reviewed" })
  void historicalFlagsDoNotExcludeEligibleRegistrations(final String column) {
    final long identity = identity();
    final long id = registration(identity);
    switch (column) {
      case "is_transfered" -> jdbc.update("UPDATE registration SET is_transfered = true WHERE id = ?", id);
      case "original_exam_session_id" -> jdbc.update(
        "UPDATE registration SET original_exam_session_id = ? WHERE id = ?",
        session.getId(),
        id
      );
      case "quarantine_id" -> {
        quarantineId =
          tx(() -> {
            final Quarantine quarantine = Factory.quarantine();
            quarantine.setDiaryNumber("cleanup-test");
            em.persist(quarantine);
            return quarantine.getId();
          });
        jdbc.update("UPDATE registration SET quarantine_id = ? WHERE id = ?", quarantineId, id);
      }
      case "reviewed" -> jdbc.update("UPDATE registration SET reviewed = now() WHERE id = ?", id);
      default -> fail("Unknown historical flag");
    }
    assertEquals(1, service.cleanupBatch(TODAY, 0).registrations());
    assertFalse(exists("registration", id));
    assertFalse(exists("identity", identity));
    if (quarantineId != null) {
      assertTrue(exists("quarantine", quarantineId));
    }
  }

  @ParameterizedTest
  @ValueSource(strings = { "registration", "identity" })
  void rollsBackWholeBatchOnUnexpectedForeignKey(final String referencedTable) {
    final long identity = identity();
    final long first = registration(identity);
    final long second = registration(identity);
    final String table = referencedTable.equals("registration")
      ? "cleanup_unknown_reference"
      : "cleanup_unknown_identity_reference";
    jdbc.execute("CREATE TABLE " + table + " (reference_id bigint REFERENCES " + referencedTable + "(id))");
    jdbc.update("INSERT INTO " + table + " VALUES (?)", referencedTable.equals("registration") ? second : identity);
    final RuntimeException exception = assertThrows(RuntimeException.class, () -> service.cleanupBatch(TODAY, 0));
    final SQLException sqlException = assertInstanceOf(
      SQLException.class,
      NestedExceptionUtils.getMostSpecificCause(exception)
    );
    assertEquals("23503", sqlException.getSQLState());
    assertTrue(sqlException.getMessage().contains(table));
    assertTrue(exists("registration", first));
    assertTrue(exists("registration", second));
    assertTrue(exists("identity", identity));
    assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class));
  }

  @Test
  void progressesThroughBatchesIncludingDraftReferences() {
    for (int i = 0; i < AbandonedRegistrationCleanupService.BATCH_SIZE; i++) {
      final long id = registration(null);
      freeRegistration(id);
    }
    final long removable = registration(identity());
    final var result = service.cleanupBatch(TODAY, 0);
    assertEquals(AbandonedRegistrationCleanupService.BATCH_SIZE, result.inspected());
    assertEquals(AbandonedRegistrationCleanupService.BATCH_SIZE, result.registrations());
    assertTrue(exists("registration", removable));
    assertEquals(1, service.cleanupBatch(TODAY, result.lastId()).registrations());
    assertFalse(exists("registration", removable));
    assertEquals(0, service.cleanupBatch(TODAY, 0).inspected());
  }

  @ParameterizedTest
  @ValueSource(strings = { "state", "form", "exam_date" })
  void rechecksCandidatesAfterConcurrentChangesWithoutLockingSelection(final String change) {
    final long identity = identity();
    final long id = registration(identity);
    tx(() -> {
      final List<Long> candidates = cleanupRepository.findCandidateIds(TODAY, 0, 100);
      assertEquals(List.of(id), candidates);
      // A separate transaction must finish while candidate selection's transaction is open.
      // Explicit FOR UPDATE/FOR SHARE locks here would block the writer and fail this test.
      concurrently(() -> {
        switch (change) {
          case "state" -> jdbc.update("UPDATE registration SET state = 'SUBMITTED' WHERE id = ?", id);
          case "form" -> jdbc.update("UPDATE registration SET form = '{}'::jsonb WHERE id = ?", id);
          case "exam_date" -> jdbc.update("UPDATE exam_date SET exam_date = ? WHERE id = ?", TODAY, date.getId());
          default -> fail("Unknown change");
        }
        return null;
      });
      assertTrue(cleanupRepository.deleteRegistrations(TODAY, candidates).isEmpty());
      return null;
    });
    assertTrue(exists("registration", id));
    assertTrue(exists("identity", identity));
    assertEquals(0, service.cleanupBatch(TODAY, 0).registrations());
  }

  @Test
  void returnsIdentityOfActuallyDeletedRegistrationAfterConcurrentReassignment() {
    final long original = identity();
    final long replacement = identity();
    final long id = registration(original);
    tx(() -> {
      final List<Long> candidates = cleanupRepository.findCandidateIds(TODAY, 0, 100);
      concurrently(() -> jdbc.update("UPDATE registration SET identity_id = ? WHERE id = ?", replacement, id));
      final var deleted = cleanupRepository.deleteRegistrations(TODAY, candidates);
      assertEquals(List.of(new AbandonedRegistrationCleanupRepository.DeletedRegistration(id, replacement)), deleted);
      assertEquals(
        1,
        cleanupRepository.deleteUnreferencedIdentities(
          deleted.stream().map(AbandonedRegistrationCleanupRepository.DeletedRegistration::identityId).toList()
        )
      );
      return null;
    });
    assertTrue(exists("identity", original));
    assertFalse(exists("identity", replacement));
  }

  @Test
  void preservesIdentityReferencedBetweenRegistrationAndIdentityDeletes() {
    final long identity = identity();
    final long id = registration(identity);
    tx(() -> {
      assertEquals(1, cleanupRepository.deleteRegistrations(TODAY, List.of(id)).size());
      concurrently(() -> registration(identity));
      assertEquals(0, cleanupRepository.deleteUnreferencedIdentities(List.of(identity)));
      return null;
    });
    assertFalse(exists("registration", id));
    assertTrue(exists("identity", identity));
  }

  @Test
  void preventsConcurrentEducationWriteFromCreatingOrphan() throws Exception {
    final long id = registration(null);
    final CountDownLatch attempted = new CountDownLatch(1);
    try (final var executor = Executors.newSingleThreadExecutor()) {
      final var insert = tx(() -> {
        assertEquals(1, cleanupRepository.deleteRegistrations(TODAY, List.of(id)).size());
        final var pending = executor.submit(() -> {
          attempted.countDown();
          return freeRegistration(id);
        });
        await(attempted);
        return pending;
      });
      final var exception = assertThrows(ExecutionException.class, () -> insert.get(10, TimeUnit.SECONDS));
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

  @ParameterizedTest
  @ValueSource(strings = { "state", "form", "exam_date", "new_link" })
  void rollsBackDraftDeletesWhenRegistrationChangesConcurrently(final String change) {
    final long identity = identity();
    final long id = registration(identity);
    loginLink(id, identity);
    freeRegistration(id);
    final var linksBefore = dependentRows("registration_login_link", id);
    final var educationBefore = dependentRows("free_registration", id);
    doAnswer(invocation -> {
        invocation.callRealMethod();
        concurrently(() -> {
          switch (change) {
            case "state" -> jdbc.update("UPDATE registration SET state = 'SUBMITTED' WHERE id = ?", id);
            case "form" -> jdbc.update("UPDATE registration SET form = '{}'::jsonb WHERE id = ?", id);
            case "exam_date" -> jdbc.update("UPDATE exam_date SET exam_date = ? WHERE id = ?", TODAY, date.getId());
            case "new_link" -> loginLink(id, identity);
            default -> fail("Unknown concurrent change");
          }
          return null;
        });
        return null;
      })
      .when(cleanupRepository)
      .deleteDraftData(anyList());
    final RuntimeException exception = assertThrows(RuntimeException.class, () -> service.cleanupBatch(TODAY, 0));
    if (change.equals("new_link")) {
      final SQLException sqlException = assertInstanceOf(
        SQLException.class,
        NestedExceptionUtils.getMostSpecificCause(exception)
      );
      assertEquals("23503", sqlException.getSQLState());
      assertEquals(2, dependentRows("registration_login_link", id).size());
    } else {
      assertInstanceOf(IllegalStateException.class, exception);
      assertTrue(exception.getMessage().contains("Cleanup eligibility changed"));
    }
    assertTrue(exists("registration", id));
    assertTrue(exists("identity", identity));
    assertTrue(dependentRows("registration_login_link", id).containsAll(linksBefore));
    assertEquals(educationBefore, dependentRows("free_registration", id));
  }

  @Test
  void removesEducationChildrenOnlyForEligibleRegistrations() {
    // These optional tables are absent from the bootstrap schema. Exercise their modeled relationship.
    for (final String table : List.of("free_attachment", "free_comment", "free_supplement_req")) {
      jdbc.execute(
        "CREATE TABLE " +
        table +
        " (id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, " +
        "free_registration_id bigint REFERENCES free_registration(free_registration_id), content text)"
      );
    }
    final long id = registration(identity());
    final long retained = registration(identity());
    jdbc.update("UPDATE registration SET state = 'SUBMITTED' WHERE id = ?", retained);
    final long free = freeRegistration(id);
    final long retainedFree = freeRegistration(retained);
    for (final String table : List.of("free_attachment", "free_comment", "free_supplement_req")) {
      jdbc.update(
        "INSERT INTO " + table + " (free_registration_id, content) VALUES (?, 'draft'), (?, 'retained')",
        free,
        retainedFree
      );
    }
    assertEquals(1, service.cleanupBatch(TODAY, 0).registrations());
    for (final String table : List.of("free_attachment", "free_comment", "free_supplement_req")) {
      assertEquals(List.of("retained"), jdbc.queryForList("SELECT content FROM " + table, String.class));
    }
    assertFalse(exists("registration", id));
    assertTrue(exists("registration", retained));
    assertEquals(1, dependentRows("free_registration", retained).size());
  }

  @Test
  void preservesEventsStatisticsAndLegacyStatisticsCursorAfterRegistrationDeletion() {
    final long id = registration(identity());
    event(id, "CREATE", "STARTED");
    event(id, "SUBMIT", "STARTED");
    final var eventsBefore = dependentRows("registration_change_event", id);
    final List<Long> eventIds = jdbc.queryForList(
      "SELECT id FROM registration_change_event WHERE registration_id = ? ORDER BY id",
      Long.class,
      id
    );
    // Match the legacy migration's cursor FK, which is not included in the bootstrap dump.
    jdbc.execute(
      "ALTER TABLE exam_session_statistics ADD CONSTRAINT cleanup_statistics_event_fk " +
      "FOREIGN KEY (last_processed_event_id) REFERENCES registration_change_event(id)"
    );
    final long statisticsId = tx(() -> {
      final var statistics = Factory.examSessionStatistics(session);
      statistics.setLastProcessedEventId(eventIds.getFirst());
      em.persist(statistics);
      return statistics.getId();
    });
    final String statisticsBefore = jdbc.queryForObject(
      "SELECT to_jsonb(s)::text FROM exam_session_statistics s WHERE id = ?",
      String.class,
      statisticsId
    );
    assertEquals(1, service.cleanupBatch(TODAY, 0).registrations());
    assertEquals(eventsBefore, dependentRows("registration_change_event", id));
    tx(() -> {
      assertEquals(id, changeEventRepository.findById(eventIds.getFirst()).orElseThrow().getRegistrationId());
      return null;
    });
    // The legacy statistics processor reads events directly; no live registration join is needed.
    assertEquals(
      List.of(eventIds.getLast()),
      jdbc.queryForList(
        "SELECT id FROM registration_change_event WHERE (exam_session_id = ? OR original_exam_session_id = ?) " +
        "AND id > COALESCE(?, -1) ORDER BY id",
        Long.class,
        session.getId(),
        session.getId(),
        eventIds.getFirst()
      )
    );
    assertEquals(
      2,
      jdbc.queryForObject("SELECT count(*) FROM registration_change_event WHERE registration_id = ?", Integer.class, id)
    );
    assertEquals(
      statisticsBefore,
      jdbc.queryForObject(
        "SELECT to_jsonb(s)::text FROM exam_session_statistics s WHERE id = ?",
        String.class,
        statisticsId
      )
    );
    assertFalse(exists("registration", id));
  }

  @ParameterizedTest
  @ValueSource(
    strings = { "fk_registration_change_event_registration", "registration_change_event_registration_id_fkey" }
  )
  void migrationRemovesEitherEventForeignKeyNameWithoutChangingEvents(final String constraint) throws Exception {
    final long id = registration(identity());
    event(id, "CREATE", "STARTED");
    final var before = dependentRows("registration_change_event", id);
    jdbc.execute(
      "ALTER TABLE registration_change_event ADD CONSTRAINT " +
      constraint +
      " FOREIGN KEY (registration_id) REFERENCES registration(id)"
    );
    try (final var source = new ClassPathResource("db/changelog/db.changelog-1.0.xml").getInputStream()) {
      final var factory = DocumentBuilderFactory.newInstance();
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      final var changes = factory.newDocumentBuilder().parse(source).getElementsByTagName("changeSet");
      boolean found = false;
      for (int i = 0; i < changes.getLength(); i++) {
        final var change = (Element) changes.item(i);
        if (change.getAttribute("id").equals("2026-12-21-preserve-registration-history-after-cleanup")) {
          jdbc.execute(change.getElementsByTagName("sql").item(0).getTextContent());
          found = true;
        }
      }
      assertTrue(found);
    }
    assertEquals(1, service.cleanupBatch(TODAY, 0).registrations());
    assertEquals(before, dependentRows("registration_change_event", id));
    assertEquals(
      2,
      jdbc.queryForObject(
        "SELECT count(*) FROM pg_constraint WHERE conrelid = 'registration_change_event'::regclass " +
        "AND confrelid = 'exam_session'::regclass AND contype = 'f'",
        Integer.class
      )
    );
  }

  private void addDependency(final String table, final long id, final long identity) {
    switch (table) {
      case "registration_login_link" -> loginLink(id, identity);
      case "login_link" -> jdbc.update(
        "INSERT INTO login_link(code, participant_id, registration_id, type, expired_link_redirect, success_redirect, expires_at) VALUES (?, ?, ?, 'REGISTRATION', '/', '/', now())",
        UUID.randomUUID().toString(),
        participant.getId(),
        id
      );
      case "registration_payment_link" -> jdbc.update(
        "INSERT INTO registration_payment_link(code, identity_id, registration_id) VALUES (?, ?, ?)",
        UUID.randomUUID().toString(),
        identity,
        id
      );
      case "free_registration" -> freeRegistration(id);
      case "registration_change_event" -> event(id, "INIT", "STARTED");
      case "exam_session_ticket" -> jdbc.update(
        "INSERT INTO exam_session_ticket(exam_date_id, exam_session_id, type, registration_id) VALUES (?, ?, 'ALL_PARTS', ?)",
        date.getId(),
        session.getId(),
        id
      );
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
      case "registration_evaluation" -> jdbc.update(
        "INSERT INTO registration_evaluation(registration_id, state) VALUES (?, 'EVALUATION_PENDING')",
        id
      );
      case "quarantine_review" -> {
        quarantineId =
          tx(() -> {
            final Quarantine quarantine = Factory.quarantine();
            quarantine.setDiaryNumber("cleanup-test");
            em.persist(quarantine);
            return quarantine.getId();
          });
        jdbc.update(
          "INSERT INTO quarantine_review(quarantine_id, registration_id, quarantined, reviewer_oid) VALUES (?, ?, false, 'test')",
          quarantineId,
          id
        );
      }
      default -> fail("Unknown dependent table");
    }
  }

  private List<String> dependentRows(final String table, final long registration) {
    return jdbc.queryForList(
      "SELECT to_jsonb(t)::text FROM " + table + " t WHERE registration_id = ?",
      String.class,
      registration
    );
  }

  private static <T> T concurrently(final Callable<T> operation) {
    final var executor = Executors.newSingleThreadExecutor();
    try {
      return executor.submit(operation).get(10, TimeUnit.SECONDS);
    } catch (final Exception e) {
      throw new IllegalStateException("Concurrent writer did not finish", e);
    } finally {
      // Do not wait for a blocked writer before the caller's transaction can roll back on failure.
      executor.shutdownNow();
    }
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
