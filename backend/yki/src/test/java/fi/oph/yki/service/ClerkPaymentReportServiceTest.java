package fi.oph.yki.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import fi.oph.yki.Factory;
import fi.oph.yki.PostgresTestcontainerConfig;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportOrganizerSummaryDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportRequestDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportRowDTO;
import fi.oph.yki.audit.AuditService;
import fi.oph.yki.audit.YkiOperation;
import fi.oph.yki.model.ExamDate;
import fi.oph.yki.model.ExamPayment;
import fi.oph.yki.model.ExamSession;
import fi.oph.yki.model.FreeRegistration;
import fi.oph.yki.model.Organizer;
import fi.oph.yki.model.Person;
import fi.oph.yki.model.Registration;
import fi.oph.yki.model.type.ExamSessionType;
import fi.oph.yki.model.type.FreeRegistrationSource;
import fi.oph.yki.model.type.PartialExamType;
import fi.oph.yki.model.type.RegistrationState;
import fi.oph.yki.repository.OrganizerCompensationScheduleRepository;
import fi.oph.yki.repository.RegistrationRepository;
import jakarta.annotation.Resource;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@WithMockUser
@DataJpaTest
@ActiveProfiles("test-postgres")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestcontainerConfig.class)
public class ClerkPaymentReportServiceTest {

  private static final String ORGANIZER_OID = "1.2.246.562.10.99999999999";
  private static final String ORGANIZER_NAME = "Testiorganisaatio";
  private static final String OTHER_ORGANIZER_OID = "1.2.246.562.10.88888888888";
  private static final String OTHER_ORGANIZER_NAME = "Aakkosissa ensimmäinen";

  private static final LocalDate EXAM_DATE = LocalDate.of(2026, 6, 15);

  @Resource
  private RegistrationRepository registrationRepository;

  @Resource
  private TestEntityManager testEntityManager;

  @Resource
  private OrganizerCompensationScheduleRepository scheduleRepository;

  @MockitoBean
  private OrganizationService organizationService;

  @MockitoBean
  private AuditService auditService;

  private ClerkPaymentReportService clerkPaymentReportService;

  private int paymentCounter = 0;

  @BeforeEach
  public void setup() {
    // Keep the synthetic amounts used to verify report totals separate from production rate data.
    for (final var schedule : scheduleRepository.findAllByOrderByEffectiveFromAsc()) {
      schedule.getRates().forEach(testEntityManager::remove);
      testEntityManager.remove(schedule);
    }
    testEntityManager.flush();
    testEntityManager.clear();
    clerkPaymentReportService =
      new ClerkPaymentReportService(
        registrationRepository,
        organizationService,
        new OrganizerCompensationService(scheduleRepository),
        auditService
      );
    final var schedule = testEntityManager.persist(Factory.organizerCompensationSchedule(LocalDate.of(2026, 1, 1)));
    for (final String level : List.of("PERUS", "KESKI", "YLIN")) {
      testEntityManager.persist(Factory.organizerCompensationRate(schedule, level));
    }
    when(organizationService.getOrganizationNames(anyCollection()))
      .thenReturn(Map.of(ORGANIZER_OID, ORGANIZER_NAME, OTHER_ORGANIZER_OID, OTHER_ORGANIZER_NAME));
  }

  @Test
  public void testFullAndPartialCompensationIsSharedAcrossLanguages() {
    final var organizer = persistOrganizer(ORGANIZER_OID);
    final var fullDate = persistExamDate(ExamSessionType.FULL);
    final var partialDate = persistExamDate(ExamSessionType.READ_SPEAK);
    for (final String language : List.of("fin", "swe")) {
      final var person = persistPerson("person-" + language, "Test", language);
      for (final var date : List.of(fullDate, partialDate)) {
        final var session = persistExamSession(organizer, date, "KESKI");
        session.setLanguage(language);
        persistRegistration(person, session, RegistrationState.COMPLETED, PartialExamType.ALL_PARTS);
      }
    }

    final var report = getPaymentReport();
    assertEquals(4, report.rows().size());
    for (final String language : List.of("suomi", "ruotsi")) {
      final var rows = report.rows().stream().filter(row -> language.equals(row.examLanguage())).toList();
      assertEquals(2, rows.size());
      for (final var row : rows) {
        assertAmount(row.partialExamListen() == 1 ? "110" : "75", row.organizerCompensation());
      }
    }
    assertEquals(4, report.organizerSummaries().get(0).registrationCount());
    assertAmount("370", report.organizerSummaries().get(0).organizerCompensation());
  }

  @Test
  public void testReportTotalsUseEachExamDateRatherThanPaymentDate() {
    final var changeDate = EXAM_DATE.plusDays(1);
    final var nextSchedule = testEntityManager.persist(Factory.organizerCompensationSchedule(changeDate));
    final var nextRate = Factory.organizerCompensationRate(nextSchedule, "KESKI");
    nextRate.setFullExam(new BigDecimal("125.75"));
    testEntityManager.persist(nextRate);
    final var organizer = persistOrganizer(ORGANIZER_OID);
    final var firstSession = persistExamSession(organizer, persistExamDate(ExamSessionType.FULL), "KESKI");
    final var laterDate = Factory.examDate();
    laterDate.setExamDate(changeDate);
    testEntityManager.persist(laterDate);
    final var secondSession = persistExamSession(organizer, laterDate, "KESKI");
    final var person = persistPerson("1.2.3.4.5", "Test", "Person");
    final var first = persistRegistration(person, firstSession, RegistrationState.COMPLETED, PartialExamType.ALL_PARTS);
    final var second = persistRegistration(
      person,
      secondSession,
      RegistrationState.PAID_AND_CANCELLED,
      PartialExamType.ALL_PARTS
    );
    persistPayment(first, "YKI-BEFORE-CHANGE", changeDate.plusDays(10).atStartOfDay());
    persistPayment(second, "YKI-AFTER-CHANGE", EXAM_DATE.minusDays(10).atStartOfDay());
    testEntityManager.flush();
    testEntityManager.clear();

    final var report = clerkPaymentReportService.getPaymentReport(
      ClerkPaymentReportRequestDTO.builder().from(EXAM_DATE).to(changeDate).build()
    );
    assertEquals(2, report.rows().size());
    assertAmount("110", report.rows().get(0).organizerCompensation());
    assertAmount("125.75", report.rows().get(1).organizerCompensation());
    assertEquals(2, report.organizerSummaries().get(0).registrationCount());
    assertAmount("235.75", report.organizerSummaries().get(0).organizerCompensation());
  }

  @Test
  public void testFullExamRegistrationIsCompensatedByLevel() {
    final Organizer organizer = persistOrganizer(ORGANIZER_OID);
    final ExamSession examSession = persistExamSession(organizer, persistExamDate(ExamSessionType.FULL), "PERUS");

    final Person person = persistPerson("1.2.3.4.5", "Henkilö", "Testi");
    person.setEmail("test@example.com");
    final Registration registration = persistRegistration(
      person,
      examSession,
      RegistrationState.COMPLETED,
      PartialExamType.ALL_PARTS
    );
    persistPayment(registration, "YKI-EXAM-1", LocalDateTime.of(2026, 3, 15, 10, 30, 0));

    final ClerkPaymentReportDTO report = getPaymentReport();

    verify(auditService).logClerkWithTarget(eq(YkiOperation.DOWNLOAD_PAYMENT_REPORT), any());

    assertEquals(1, report.rows().size());
    final ClerkPaymentReportRowDTO row = report.rows().get(0);
    assertEquals(ORGANIZER_NAME, row.organizer());
    assertEquals("Henkilö", row.lastName());
    assertEquals("Testi", row.firstName());
    assertEquals("test@example.com", row.email());
    assertEquals(List.of(RegistrationState.COMPLETED), row.registrationStates());
    assertEquals("2026-03-15 10:30:00", row.paidAt());
    assertEquals(EXAM_DATE, row.examDate());
    assertNull(row.originalExamDate());
    assertEquals("suomi", row.examLanguage());
    assertEquals("Perustaso", row.examLevel());
    assertSubtests(row, 1, 1, 1, 1);
    assertEquals("YKI-EXAM-1", row.reference());
    assertAmount("100", row.organizerCompensation());
    assertNull(row.frSource());
    assertNull(row.frIsForeign());
    assertNull(row.frMatriculationExam());
    assertNull(row.frEb());
    assertNull(row.frDia());
    assertNull(row.frHigherEducationConcluded());
    assertNull(row.frHigherEducationEnrolled());
  }

  @Test
  public void testRegistrationsOfOnePersonInOneExamSessionWithSameStateAreOneRow() {
    final Organizer organizer = persistOrganizer(ORGANIZER_OID);
    final ExamSession examSession = persistExamSession(organizer, persistExamDate(ExamSessionType.READ_SPEAK), "KESKI");

    final Person person = persistPerson("1.2.3.4.5", "Henkilö", "Testi");
    final Registration read = persistRegistration(
      person,
      examSession,
      RegistrationState.COMPLETED,
      PartialExamType.READ
    );
    final Registration speak = persistRegistration(
      person,
      examSession,
      RegistrationState.COMPLETED,
      PartialExamType.SPEAK
    );
    persistPayment(read, "YKI-EXAM-READ", LocalDateTime.of(2026, 3, 15, 10, 0, 0));
    persistPayment(speak, "YKI-EXAM-SPEAK", LocalDateTime.of(2026, 3, 16, 11, 0, 0));

    final ClerkPaymentReportDTO report = getPaymentReport();

    assertEquals(1, report.rows().size());
    final ClerkPaymentReportRowDTO row = report.rows().get(0);
    assertEquals(List.of(RegistrationState.COMPLETED, RegistrationState.COMPLETED), row.registrationStates());
    assertSubtests(row, 1, 0, 1, 0);
    assertEquals("2026-03-15 10:00:00, 2026-03-16 11:00:00", row.paidAt());
    assertEquals("YKI-EXAM-READ, YKI-EXAM-SPEAK", row.reference());
    assertAmount("75", row.organizerCompensation());

    assertEquals(1, report.organizerSummaries().size());
    final ClerkPaymentReportOrganizerSummaryDTO summary = report.organizerSummaries().get(0);
    assertEquals(ORGANIZER_NAME, summary.organizer());
    assertEquals(2, summary.registrationCount());
    assertAmount("75", summary.organizerCompensation());
  }

  @Test
  public void testRegistrationWithSeveralPaymentsIsCompensatedOnce() {
    final Organizer organizer = persistOrganizer(ORGANIZER_OID);
    final ExamSession examSession = persistExamSession(organizer, persistExamDate(ExamSessionType.FULL), "KESKI");

    final Registration registration = persistRegistration(
      persistPerson("1.2.3.4.5", "Henkilö", "Testi"),
      examSession,
      RegistrationState.COMPLETED,
      PartialExamType.ALL_PARTS
    );
    persistPayment(registration, "YKI-EXAM-1", LocalDateTime.of(2026, 3, 15, 10, 0, 0));
    persistPayment(registration, "YKI-EXAM-2", LocalDateTime.of(2026, 3, 15, 10, 5, 0));

    final ClerkPaymentReportDTO report = getPaymentReport();

    assertEquals(1, report.rows().size());
    assertEquals(List.of(RegistrationState.COMPLETED), report.rows().get(0).registrationStates());
    assertEquals("YKI-EXAM-1, YKI-EXAM-2", report.rows().get(0).reference());
    assertAmount("110", report.rows().get(0).organizerCompensation());
    assertEquals(1, report.organizerSummaries().get(0).registrationCount());
    assertAmount("110", report.organizerSummaries().get(0).organizerCompensation());
  }

  @ParameterizedTest
  @CsvSource({ "YLIN, fin, 120", "YLIN, swe, 120", "KESKI, fin, 110", "KESKI, swe, 110" })
  public void testFreeFullRegistrationReceivesNormalCompensation(
    final String level,
    final String language,
    final String expectedCompensation
  ) {
    final Organizer organizer = persistOrganizer(ORGANIZER_OID);
    final ExamSession session = persistExamSession(organizer, persistExamDate(ExamSessionType.FULL), level);
    session.setLanguage(language);
    final Registration free = persistRegistration(
      persistPerson("1.2.3.4.5", "Free", "Full"),
      session,
      RegistrationState.COMPLETED,
      PartialExamType.ALL_PARTS
    );
    testEntityManager.persist(Factory.freeRegistration(free));

    final ClerkPaymentReportDTO report = getPaymentReport();
    assertEquals(1, report.rows().size());
    assertSubtests(report.rows().get(0), 1, 1, 1, 1);
    assertNull(report.rows().get(0).reference());
    assertNull(report.rows().get(0).paidAt());
    assertAmount(expectedCompensation, report.rows().get(0).organizerCompensation());
    assertEquals(1, report.organizerSummaries().get(0).registrationCount());
    assertAmount(expectedCompensation, report.organizerSummaries().get(0).organizerCompensation());
    assertEquals("KOSKI", report.rows().get(0).frSource());
    assertEquals(true, report.rows().get(0).frMatriculationExam());
    assertEquals(false, report.rows().get(0).frIsForeign());
  }

  @Test
  public void testDifferentStatesAreGroupedWithBothSubtestsAndPayments() {
    final Organizer organizer = persistOrganizer(ORGANIZER_OID);
    final ExamSession session = persistExamSession(organizer, persistExamDate(ExamSessionType.READ_SPEAK), "KESKI");
    final Person person = persistPerson("1.2.3.4.5", "Paid", "Partial");
    final Registration read = persistRegistration(person, session, RegistrationState.COMPLETED, PartialExamType.READ);
    final Registration speak = persistRegistration(
      person,
      session,
      RegistrationState.PAID_AND_CANCELLED,
      PartialExamType.SPEAK
    );
    persistPayment(read, "YKI-READ", LocalDateTime.of(2026, 3, 14, 9, 0));
    persistPayment(speak, "YKI-PAID-1", LocalDateTime.of(2026, 3, 15, 10, 0));
    persistPayment(speak, "YKI-PAID-2", LocalDateTime.of(2026, 3, 15, 10, 5));

    final ClerkPaymentReportDTO report = getPaymentReport();
    assertEquals(1, report.rows().size());
    final ClerkPaymentReportRowDTO row = report.rows().get(0);
    assertEquals(List.of(RegistrationState.COMPLETED, RegistrationState.PAID_AND_CANCELLED), row.registrationStates());
    assertSubtests(row, 1, 0, 1, 0);
    assertAmount("75", row.organizerCompensation());
    assertEquals("YKI-READ, YKI-PAID-1, YKI-PAID-2", row.reference());
    assertEquals("2026-03-14 09:00:00, 2026-03-15 10:00:00, 2026-03-15 10:05:00", row.paidAt());
    assertEquals(2, report.organizerSummaries().get(0).registrationCount());
    assertAmount("75", report.organizerSummaries().get(0).organizerCompensation());
    assertNull(row.frSource());
    assertNull(row.frMatriculationExam());
  }

  @Test
  public void testGroupedFreeRegistrationsMergeSourcesAndEducationFlags() {
    final Organizer organizer = persistOrganizer(ORGANIZER_OID);
    final ExamSession session = persistExamSession(organizer, persistExamDate(ExamSessionType.READ_SPEAK), "KESKI");
    final Person person = persistPerson("1.2.3.4.5", "Free", "Partial");
    final Registration read = persistRegistration(person, session, RegistrationState.COMPLETED, PartialExamType.READ);
    final FreeRegistration freeRead = Factory.freeRegistration(read);
    freeRead.setIsForeignEducation(null);
    freeRead.setHigherEducationConcluded(true);
    testEntityManager.persist(freeRead);

    final Registration speak = persistRegistration(
      person,
      session,
      RegistrationState.PAID_AND_CANCELLED,
      PartialExamType.SPEAK
    );
    final FreeRegistration freeSpeak = Factory.freeRegistration(speak);
    freeSpeak.setSource(FreeRegistrationSource.USER);
    freeSpeak.setIsForeignEducation(null);
    freeSpeak.setMatriculationExam(false);
    freeSpeak.setEb(true);
    freeSpeak.setDia(true);
    freeSpeak.setHigherEducationEnrolled(true);
    testEntityManager.persist(freeSpeak);
    persistPayment(speak, "YKI-FREE-1", LocalDateTime.of(2026, 3, 15, 10, 0));
    persistPayment(speak, "YKI-FREE-2", LocalDateTime.of(2026, 3, 15, 10, 5));

    final ClerkPaymentReportDTO report = getPaymentReport();
    assertEquals(1, report.rows().size());
    final ClerkPaymentReportRowDTO row = report.rows().get(0);
    assertEquals(List.of(RegistrationState.COMPLETED, RegistrationState.PAID_AND_CANCELLED), row.registrationStates());
    assertEquals("KOSKI, Asiakas", row.frSource());
    assertNull(row.frIsForeign());
    assertEquals(true, row.frMatriculationExam());
    assertEquals(true, row.frEb());
    assertEquals(true, row.frDia());
    assertEquals(true, row.frHigherEducationConcluded());
    assertEquals(true, row.frHigherEducationEnrolled());
    assertSubtests(row, 1, 0, 1, 0);
    assertAmount("75", row.organizerCompensation());
    assertEquals(2, report.organizerSummaries().get(0).registrationCount());
    assertAmount("75", report.organizerSummaries().get(0).organizerCompensation());

    final FreeRegistration sameSource = testEntityManager.find(FreeRegistration.class, freeSpeak.getId());
    sameSource.setSource(FreeRegistrationSource.KOSKI);
    sameSource.setIsForeignEducation(false);
    final ClerkPaymentReportRowDTO updated = getPaymentReport().rows().get(0);
    assertEquals("KOSKI", updated.frSource());
    assertEquals(false, updated.frIsForeign());
  }

  @Test
  public void testRowsAndOrganizerSummariesAreSortedAndSummedByOrganizer() {
    final Organizer organizer = persistOrganizer(ORGANIZER_OID);
    final Organizer otherOrganizer = persistOrganizer(OTHER_ORGANIZER_OID);
    final ExamDate examDate = persistExamDate(ExamSessionType.LISTEN_WRITE);
    final ExamSession examSession = persistExamSession(organizer, examDate, "KESKI");
    final ExamSession otherExamSession = persistExamSession(otherOrganizer, examDate, "KESKI");

    persistRegistration(
      persistPerson("1.2.3.4.6", "Virtanen", "Bertta"),
      examSession,
      RegistrationState.COMPLETED,
      PartialExamType.ALL_PARTS
    );
    persistRegistration(
      persistPerson("1.2.3.4.7", "Korhonen", "Anna"),
      examSession,
      RegistrationState.COMPLETED,
      PartialExamType.LISTEN
    );
    persistRegistration(
      persistPerson("1.2.3.4.8", "Mäkinen", "Cecilia"),
      otherExamSession,
      RegistrationState.COMPLETED,
      PartialExamType.WRITE
    );

    final ClerkPaymentReportDTO report = getPaymentReport();

    assertEquals(
      List.of("Mäkinen", "Korhonen", "Virtanen"),
      report.rows().stream().map(ClerkPaymentReportRowDTO::lastName).toList()
    );
    assertSubtests(report.rows().get(0), 0, 0, 0, 1);
    assertSubtests(report.rows().get(1), 0, 1, 0, 0);
    assertSubtests(report.rows().get(2), 0, 1, 0, 1);
    assertNull(report.rows().get(2).paidAt());
    assertNull(report.rows().get(2).reference());

    assertEquals(2, report.organizerSummaries().size());
    final ClerkPaymentReportOrganizerSummaryDTO otherSummary = report.organizerSummaries().get(0);
    assertEquals(OTHER_ORGANIZER_NAME, otherSummary.organizer());
    assertEquals(1, otherSummary.registrationCount());
    assertAmount("40", otherSummary.organizerCompensation());
    final ClerkPaymentReportOrganizerSummaryDTO summary = report.organizerSummaries().get(1);
    assertEquals(ORGANIZER_NAME, summary.organizer());
    assertEquals(2, summary.registrationCount());
    assertAmount("93", summary.organizerCompensation());
  }

  private ClerkPaymentReportDTO getPaymentReport() {
    testEntityManager.flush();
    testEntityManager.clear();

    return clerkPaymentReportService.getPaymentReport(
      ClerkPaymentReportRequestDTO.builder().from(EXAM_DATE).to(EXAM_DATE).build()
    );
  }

  private static void assertSubtests(
    final ClerkPaymentReportRowDTO row,
    final int read,
    final int listen,
    final int speak,
    final int write
  ) {
    assertEquals(read, row.partialExamRead());
    assertEquals(listen, row.partialExamListen());
    assertEquals(speak, row.partialExamSpeak());
    assertEquals(write, row.partialExamWrite());
  }

  private static void assertAmount(final String expected, final BigDecimal actual) {
    assertEquals(0, new BigDecimal(expected).compareTo(actual), "expected " + expected + " but was " + actual);
  }

  private Organizer persistOrganizer(final String oid) {
    final Organizer organizer = Factory.organizer();
    organizer.setOid(oid);

    return testEntityManager.persist(organizer);
  }

  private ExamDate persistExamDate(final ExamSessionType examSessionType) {
    final ExamDate examDate = Factory.examDate();
    examDate.setExamDate(EXAM_DATE);
    examDate.setExamType(examSessionType);

    return testEntityManager.persist(examDate);
  }

  private ExamSession persistExamSession(final Organizer organizer, final ExamDate examDate, final String level) {
    final ExamSession examSession = Factory.examSession(examDate);
    examSession.setOrganizer(organizer);
    examSession.setType(examDate.getExamType());
    examSession.setLevel(level);
    examSession.setMaxParticipantsReadListen(20);
    examSession.setMaxParticipantsSpeakWrite(20);

    return testEntityManager.persist(examSession);
  }

  private Person persistPerson(final String oid, final String lastName, final String firstName) {
    final Person person = Factory.person();
    person.setOid(oid);
    person.setLastName(lastName);
    person.setFirstName(firstName);

    return testEntityManager.persist(person);
  }

  private Registration persistRegistration(
    final Person person,
    final ExamSession examSession,
    final RegistrationState state,
    final PartialExamType partialExamType
  ) {
    final Registration registration = Factory.registration(person);
    registration.setExamSession(examSession);
    registration.setState(state);
    registration.setPartialExamType(partialExamType);

    return testEntityManager.persist(registration);
  }

  private void persistPayment(final Registration registration, final String reference, final LocalDateTime paidAt) {
    paymentCounter++;
    final ExamPayment payment = Factory.examPayment(registration);
    payment.setReference(reference);
    payment.setTransactionId("txn-" + paymentCounter);
    payment.setHref("https://pay.example.com/" + paymentCounter);
    payment.setPaidAt(paidAt);

    testEntityManager.persist(payment);
  }
}
