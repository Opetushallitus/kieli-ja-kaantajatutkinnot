package fi.oph.yki.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fi.oph.yki.Factory;
import fi.oph.yki.PostgresTestcontainerConfig;
import fi.oph.yki.model.ExamDate;
import fi.oph.yki.model.ExamPayment;
import fi.oph.yki.model.ExamSession;
import fi.oph.yki.model.FreeRegistration;
import fi.oph.yki.model.Identity;
import fi.oph.yki.model.Organizer;
import fi.oph.yki.model.Person;
import fi.oph.yki.model.Registration;
import fi.oph.yki.model.type.ExamSessionType;
import fi.oph.yki.model.type.PartialExamType;
import fi.oph.yki.model.type.PaymentState;
import fi.oph.yki.model.type.RegistrationState;
import jakarta.annotation.Resource;
import java.time.LocalDate;
import java.util.List;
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
class RegistrationRepositoryTest {

  private static final String PAYMENT_REPORT_ORGANIZER_OID = "1.2.246.562.10.00000000001";
  private static final LocalDate PAYMENT_REPORT_EXAM_DATE = LocalDate.of(2026, 6, 15);

  @Resource
  private RegistrationRepository registrationRepository;

  @Resource
  private TestEntityManager entityManager;

  // Dates are kept several days clear of every boundary in the eligibility window. The query reads
  // the database's current_date and within_dt_range's 10:00/16:00 Helsinki cut-offs, while these
  // fixtures use the JVM's LocalDate.now(), and the two need not agree near midnight.

  @Test
  public void testSessionWithOpenRegistrationIsCandidate() {
    final LocalDate today = LocalDate.now();
    final ExamSession session = persistSessionWithQueue(
      today.minusDays(3),
      today.plusDays(3),
      today.plusDays(30),
      RegistrationState.SUBMITTED
    );

    assertTrue(registrationRepository.findExamSessionIdsWithQueueToLift().contains(session.getId()));
  }

  @Test
  public void testSessionWithClosedRegistrationAndExamOverAWeekAwayIsCandidate() {
    final LocalDate today = LocalDate.now();
    final ExamSession session = persistSessionWithQueue(
      today.minusDays(30),
      today.minusDays(3),
      today.plusDays(10),
      RegistrationState.SUBMITTED
    );

    assertTrue(registrationRepository.findExamSessionIdsWithQueueToLift().contains(session.getId()));
  }

  @Test
  public void testSessionWithClosedRegistrationAndExamUnderAWeekAwayIsNotCandidate() {
    final LocalDate today = LocalDate.now();
    final ExamSession session = persistSessionWithQueue(
      today.minusDays(30),
      today.minusDays(3),
      today.plusDays(4),
      RegistrationState.SUBMITTED
    );

    assertFalse(registrationRepository.findExamSessionIdsWithQueueToLift().contains(session.getId()));
  }

  @Test
  public void testSessionWithRegistrationNotYetOpenIsNotCandidate() {
    final LocalDate today = LocalDate.now();
    final ExamSession session = persistSessionWithQueue(
      today.plusDays(3),
      today.plusDays(10),
      today.plusDays(30),
      RegistrationState.SUBMITTED
    );

    assertFalse(registrationRepository.findExamSessionIdsWithQueueToLift().contains(session.getId()));
  }

  @Test
  public void testSessionWithOnlyStartedQueueRegistrationsIsNotCandidate() {
    final LocalDate today = LocalDate.now();
    final ExamSession session = persistSessionWithQueue(
      today.minusDays(3),
      today.plusDays(3),
      today.plusDays(30),
      RegistrationState.STARTED
    );

    assertFalse(registrationRepository.findExamSessionIdsWithQueueToLift().contains(session.getId()));
  }

  @Test
  public void testSessionWithoutQueueIsNotCandidate() {
    final LocalDate today = LocalDate.now();
    final ExamSession session = persistFullSession(today.minusDays(3), today.plusDays(3), today.plusDays(30));

    assertFalse(registrationRepository.findExamSessionIdsWithQueueToLift().contains(session.getId()));
  }

  @Test
  public void testFindConflictingRegistrationsReturnsRegistrationOnSameExamDate() {
    final ExamDate date = Factory.examDate();
    entityManager.persist(date);
    final ExamSession session = Factory.examSession(date);
    entityManager.persist(session);
    final ExamSession otherSession = Factory.examSession(date);
    otherSession.setLanguage("swe");
    entityManager.persist(otherSession);
    final Identity identity = entityManager.persist(Factory.identity());
    final Person person = entityManager.persist(Factory.person());
    final Registration registration = Factory.registration(person);
    registration.setExamSession(session);
    registration.setIdentity(identity);
    registration.setState(RegistrationState.STARTED);
    entityManager.persist(registration);
    entityManager.flush();
    entityManager.clear();

    final ConflictingRegistrationProjection conflicting = registrationRepository
      .findConflictingRegistration(
        identity.getId(),
        date.getId(),
        otherSession.getId(),
        PartialExamType.ALL_PARTS.name()
      )
      .orElseThrow();

    assertEquals(registration.getId(), conflicting.getId());
    assertEquals(session.getId(), conflicting.getExamSessionId());
    assertEquals(RegistrationState.STARTED, conflicting.getState());
  }

  @Test
  public void testFindConflictingRegistrationsIgnoresOtherIdentity() {
    final ExamDate date = Factory.examDate();
    entityManager.persist(date);
    final ExamSession session = Factory.examSession(date);
    entityManager.persist(session);
    final Identity identity = entityManager.persist(Factory.identity());
    final Identity otherIdentity = entityManager.persist(Factory.identity());
    final Person person = entityManager.persist(Factory.person());
    final Registration registration = Factory.registration(person);
    registration.setExamSession(session);
    registration.setIdentity(otherIdentity);
    entityManager.persist(registration);
    entityManager.flush();

    assertTrue(
      registrationRepository
        .findConflictingRegistration(identity.getId(), date.getId(), session.getId(), PartialExamType.ALL_PARTS.name())
        .isEmpty()
    );
  }

  @Test
  public void testPaymentReportRowsIncludeEligibleFreeRegistrations() {
    final ExamSession session = persistPaymentReportSession(PAYMENT_REPORT_ORGANIZER_OID, PAYMENT_REPORT_EXAM_DATE);

    final Registration completed = persistPaymentReportRegistration(session, "1.2.3.5.1", RegistrationState.COMPLETED);
    final Registration paidAndCancelled = persistPaymentReportRegistration(
      session,
      "1.2.3.5.2",
      RegistrationState.PAID_AND_CANCELLED
    );
    persistPaymentReportRegistration(session, "1.2.3.5.3", RegistrationState.SUBMITTED);
    persistPaymentReportRegistration(session, "1.2.3.5.4", RegistrationState.CANCELLED);
    persistPaymentReportRegistration(session, "1.2.3.5.5", RegistrationState.EXPIRED);
    final Registration free = persistPaymentReportRegistration(session, "1.2.3.5.6", RegistrationState.COMPLETED);
    final FreeRegistration freeRegistration = Factory.freeRegistration(free);
    freeRegistration.setIsForeignEducation(null);
    freeRegistration.setDia(true);
    freeRegistration.setHigherEducationEnrolled(true);
    entityManager.persist(freeRegistration);
    entityManager.flush();

    assertEquals(
      List.of(completed.getId(), paidAndCancelled.getId(), free.getId()),
      paymentReportRegistrationIds(PAYMENT_REPORT_EXAM_DATE, PAYMENT_REPORT_EXAM_DATE, null)
    );
    final List<PaymentReportProjection> rows = registrationRepository.findPaymentReportRows(
      PAYMENT_REPORT_EXAM_DATE,
      PAYMENT_REPORT_EXAM_DATE,
      null,
      null
    );
    assertFalse(rows.get(0).getFreeRegistration());
    assertEquals("COMPLETED", rows.get(0).getRegistrationState());
    assertEquals("PAID_AND_CANCELLED", rows.get(1).getRegistrationState());
    assertNull(rows.get(0).getFrSource());
    assertNull(rows.get(0).getFrMatriculationExam());
    assertTrue(rows.get(2).getFreeRegistration());
    final PaymentReportProjection freeRow = rows.get(2);
    assertEquals("KOSKI", freeRow.getFrSource());
    assertNull(freeRow.getFrIsForeign());
    assertEquals(true, freeRow.getFrMatriculationExam());
    assertEquals(false, freeRow.getFrEb());
    assertEquals(true, freeRow.getFrDia());
    assertEquals(false, freeRow.getFrHigherEducationConcluded());
    assertEquals(true, freeRow.getFrHigherEducationEnrolled());
  }

  @Test
  public void testPaymentReportRowsAreLimitedByExamDate() {
    final LocalDate from = PAYMENT_REPORT_EXAM_DATE;
    final LocalDate to = from.plusDays(7);

    persistPaymentReportRegistration(
      persistPaymentReportSession(PAYMENT_REPORT_ORGANIZER_OID, from.minusDays(1)),
      "1.2.3.5.1",
      RegistrationState.COMPLETED
    );
    final Registration onFrom = persistPaymentReportRegistration(
      persistPaymentReportSession("1.2.246.562.10.00000000002", from),
      "1.2.3.5.2",
      RegistrationState.COMPLETED
    );
    final Registration onTo = persistPaymentReportRegistration(
      persistPaymentReportSession("1.2.246.562.10.00000000003", to),
      "1.2.3.5.3",
      RegistrationState.COMPLETED
    );
    persistPaymentReportRegistration(
      persistPaymentReportSession("1.2.246.562.10.00000000004", to.plusDays(1)),
      "1.2.3.5.4",
      RegistrationState.COMPLETED
    );
    entityManager.flush();

    assertEquals(List.of(onFrom.getId(), onTo.getId()), paymentReportRegistrationIds(from, to, null));
  }

  @Test
  public void testPaymentReportRowsAreLimitedByOrganizer() {
    final String otherOrganizerOid = "1.2.246.562.10.00000000002";
    final Registration registration = persistPaymentReportRegistration(
      persistPaymentReportSession(PAYMENT_REPORT_ORGANIZER_OID, PAYMENT_REPORT_EXAM_DATE),
      "1.2.3.5.1",
      RegistrationState.COMPLETED
    );
    final Registration otherRegistration = persistPaymentReportRegistration(
      persistPaymentReportSession(otherOrganizerOid, PAYMENT_REPORT_EXAM_DATE),
      "1.2.3.5.2",
      RegistrationState.COMPLETED
    );
    entityManager.flush();

    assertEquals(
      List.of(otherRegistration.getId()),
      paymentReportRegistrationIds(
        PAYMENT_REPORT_EXAM_DATE,
        PAYMENT_REPORT_EXAM_DATE,
        new String[] { otherOrganizerOid }
      )
    );
    assertEquals(
      List.of(registration.getId(), otherRegistration.getId()),
      paymentReportRegistrationIds(
        PAYMENT_REPORT_EXAM_DATE,
        PAYMENT_REPORT_EXAM_DATE,
        new String[] { PAYMENT_REPORT_ORGANIZER_OID, otherOrganizerOid }
      )
    );
  }

  @Test
  public void testPaymentReportRowsAreLimitedToOneSessionOnTheSameDate() {
    final ExamSession session = persistPaymentReportSession(PAYMENT_REPORT_ORGANIZER_OID, PAYMENT_REPORT_EXAM_DATE);
    final ExamSession otherSession = Factory.examSession(session.getExamDate());
    otherSession.setOrganizer(session.getOrganizer());
    entityManager.persist(otherSession);
    final Registration included = persistPaymentReportRegistration(session, "1.2.3.5.1", RegistrationState.COMPLETED);
    persistPaymentReportRegistration(otherSession, "1.2.3.5.2", RegistrationState.COMPLETED);
    entityManager.flush();

    final List<PaymentReportProjection> rows = registrationRepository.findPaymentReportRows(
      PAYMENT_REPORT_EXAM_DATE,
      PAYMENT_REPORT_EXAM_DATE,
      new String[] { PAYMENT_REPORT_ORGANIZER_OID },
      session.getId()
    );
    assertEquals(List.of(included.getId()), rows.stream().map(PaymentReportProjection::getRegistrationId).toList());
    assertTrue(
      registrationRepository
        .findPaymentReportRows(
          PAYMENT_REPORT_EXAM_DATE,
          PAYMENT_REPORT_EXAM_DATE,
          new String[] { "another-organizer" },
          session.getId()
        )
        .isEmpty()
    );
  }

  @Test
  public void testPaymentReportRowsHaveOnlyPaidPayments() {
    final Registration registration = persistPaymentReportRegistration(
      persistPaymentReportSession(PAYMENT_REPORT_ORGANIZER_OID, PAYMENT_REPORT_EXAM_DATE),
      "1.2.3.5.1",
      RegistrationState.COMPLETED
    );
    final ExamPayment unpaid = Factory.examPayment(registration);
    unpaid.setState(PaymentState.UNPAID);
    unpaid.setReference("YKI-UNPAID");
    unpaid.setTransactionId("txn-unpaid");
    unpaid.setHref("https://pay.example.com/unpaid");
    unpaid.setPaidAt(null);
    entityManager.persist(unpaid);
    entityManager.persist(Factory.examPayment(registration));
    entityManager.flush();

    final List<PaymentReportProjection> rows = registrationRepository.findPaymentReportRows(
      PAYMENT_REPORT_EXAM_DATE,
      PAYMENT_REPORT_EXAM_DATE,
      null,
      null
    );

    assertEquals(1, rows.size());
    assertEquals("YKI-1", rows.get(0).getReference());
    assertEquals("FULL", rows.get(0).getExamSessionType());
    assertEquals("ALL_PARTS", rows.get(0).getPartialExamType());
    assertEquals(PAYMENT_REPORT_ORGANIZER_OID, rows.get(0).getOrganizerOid());
  }

  private List<Long> paymentReportRegistrationIds(final LocalDate from, final LocalDate to, final String[] organizers) {
    return registrationRepository
      .findPaymentReportRows(from, to, organizers, null)
      .stream()
      .map(PaymentReportProjection::getRegistrationId)
      .toList();
  }

  private ExamSession persistPaymentReportSession(final String organizerOid, final LocalDate examDate) {
    final Organizer organizer = Factory.organizer();
    organizer.setOid(organizerOid);
    entityManager.persist(organizer);

    final ExamDate date = Factory.examDate();
    date.setExamDate(examDate);
    entityManager.persist(date);

    final ExamSession session = Factory.examSession(date);
    session.setOrganizer(organizer);

    return entityManager.persist(session);
  }

  private Registration persistPaymentReportRegistration(
    final ExamSession session,
    final String personOid,
    final RegistrationState state
  ) {
    final Person person = Factory.person();
    person.setOid(personOid);
    entityManager.persist(person);

    final Registration registration = Factory.registration(person);
    registration.setExamSession(session);
    registration.setState(state);

    return entityManager.persist(registration);
  }

  /**
   * A FULL session of one place, already taken by an admission, so that participant_limit_trigger
   * accepts a queued registration after it.
   */
  private ExamSession persistFullSession(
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
    session.setMaxParticipants(1);
    entityManager.persist(session);

    final Person person = Factory.person();
    entityManager.persist(person);
    final Registration admission = Factory.registration(person);
    admission.setExamSession(session);
    entityManager.persist(admission);
    entityManager.flush();

    return session;
  }

  private ExamSession persistSessionWithQueue(
    final LocalDate registrationStartDate,
    final LocalDate registrationEndDate,
    final LocalDate examDate,
    final RegistrationState queuedState
  ) {
    final ExamSession session = persistFullSession(registrationStartDate, registrationEndDate, examDate);

    final Person person = Factory.person();
    person.setOid("1.2.3.4.6");
    entityManager.persist(person);
    final Registration queued = Factory.queuedRegistration(person, PartialExamType.ALL_PARTS);
    queued.setExamSession(session);
    queued.setState(queuedState);
    entityManager.persist(queued);
    entityManager.flush();

    return session;
  }
}
