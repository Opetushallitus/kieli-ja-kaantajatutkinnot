package fi.oph.yki.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import fi.oph.yki.Factory;
import fi.oph.yki.PostgresTestcontainerConfig;
import fi.oph.yki.api.dto.clerk.ClerkExamSessionCreateDTO;
import fi.oph.yki.api.dto.clerk.ClerkExamSessionDTO;
import fi.oph.yki.api.dto.clerk.ClerkExamSessionLocationCreateDTO;
import fi.oph.yki.api.dto.clerk.ClerkExamSessionSummaryDTO;
import fi.oph.yki.api.dto.clerk.ClerkExamSessionUpdateDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportRequestDTO;
import fi.oph.yki.api.dto.clerk.ClerkRegistrationDTO;
import fi.oph.yki.audit.AuditService;
import fi.oph.yki.audit.LoggerImpl;
import fi.oph.yki.config.Constants;
import fi.oph.yki.model.ExamDate;
import fi.oph.yki.model.ExamSession;
import fi.oph.yki.model.ExamSessionLocation;
import fi.oph.yki.model.Person;
import fi.oph.yki.model.Registration;
import fi.oph.yki.model.type.ExamSessionType;
import fi.oph.yki.model.type.PartialExamType;
import fi.oph.yki.model.type.RegistrationKind;
import fi.oph.yki.model.type.RegistrationState;
import fi.oph.yki.onr.OnrService;
import fi.oph.yki.onr.dto.PersonalDataDTO;
import fi.oph.yki.repository.ExamDateRepository;
import fi.oph.yki.repository.ExamSessionRepository;
import fi.oph.yki.repository.OrganizerRepository;
import fi.oph.yki.repository.RegistrationRepository;
import fi.oph.yki.util.exception.APIException;
import fi.oph.yki.util.exception.APIExceptionType;
import fi.vm.sade.auditlog.ApplicationType;
import fi.vm.sade.auditlog.Audit;
import jakarta.annotation.Resource;
import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.hibernate.Hibernate;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@WithMockUser
@DataJpaTest
@ActiveProfiles("test-postgres")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestcontainerConfig.class)
public class ClerkExamSessionServiceTest {

  @Resource
  private ExamSessionRepository examSessionRepository;

  @Resource
  private RegistrationRepository registrationRepository;

  @Resource
  private ExamDateRepository examDateRepository;

  @Resource
  private OrganizerRepository organizerRepository;

  @MockitoBean
  private OnrService onrService;

  @MockitoBean
  private ClerkPaymentReportService clerkPaymentReportService;

  @Resource
  private TestEntityManager entityManager;

  private final ObjectMapper objectMapper = new ObjectMapper();

  private ClerkExamSessionService clerkExamSessionService;

  @BeforeEach
  public void setup() {
    final AuditService auditService = new AuditService(
      new Audit(new LoggerImpl(), Constants.SERVICENAME, ApplicationType.VIRKAILIJA)
    );
    clerkExamSessionService =
      new ClerkExamSessionService(
        examSessionRepository,
        registrationRepository,
        examDateRepository,
        organizerRepository,
        auditService,
        onrService,
        clerkPaymentReportService
      );
  }

  @Test
  public void testOrganizerPaymentReportIsScopedToOwnedSession() throws Exception {
    final var organizer = entityManager.persist(Factory.organizer());
    final var date = entityManager.persist(Factory.examDate());
    final var session = Factory.examSession(date);
    session.setOrganizer(organizer);
    entityManager.persistAndFlush(session);
    final var request = ClerkPaymentReportRequestDTO
      .builder()
      .from(date.getExamDate())
      .to(date.getExamDate())
      .organizers(List.of(organizer.getOid()))
      .build();
    when(clerkPaymentReportService.getPaymentReport(request, session.getId()))
      .thenReturn(ClerkPaymentReportDTO.builder().rows(List.of()).organizerSummaries(List.of()).build());

    final var response = new MockHttpServletResponse();
    clerkExamSessionService
      .getPaymentReportExcel(organizer.getOid(), session.getId())
      .render(Map.of(), new MockHttpServletRequest(), response);
    try (final var workbook = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
      assertEquals(2, workbook.getNumberOfSheets());
      assertEquals("Tutkintomaksut", workbook.getSheetName(0));
      assertEquals("Laskutusoikeus", workbook.getSheetName(1));
      assertEquals(14, workbook.getSheetAt(0).getRow(0).getLastCellNum());
    }
    verify(clerkPaymentReportService).getPaymentReport(request, session.getId());
    verifyNoInteractions(onrService);
  }

  @Test
  public void testOrganizerCannotDownloadAnotherOrganizersPaymentReport() {
    final var organizer = entityManager.persist(Factory.organizer());
    final var otherOrganizer = Factory.organizer();
    otherOrganizer.setOid("1.2.246.562.10.00000000002");
    entityManager.persist(otherOrganizer);
    final var date = entityManager.persist(Factory.examDate());
    final var session = Factory.examSession(date);
    session.setOrganizer(otherOrganizer);
    entityManager.persistAndFlush(session);

    assertThrows(
      AccessDeniedException.class,
      () -> clerkExamSessionService.getPaymentReportExcel(organizer.getOid(), session.getId())
    );
    verifyNoInteractions(clerkPaymentReportService);
  }

  @Test
  public void testGetExamSessionsByLanguageAndLevelOrdersNewestFirstIncludingPastDates() {
    final LocalDate today = LocalDate.now();
    final LocalDate oldestDate = today.minusYears(2);
    final LocalDate futureDate = today.plusMonths(2);
    final LocalDate recentDate = today.minusMonths(2);

    for (final LocalDate date : List.of(oldestDate, futureDate, recentDate)) {
      final ExamDate examDate = Factory.examDate();
      examDate.setExamDate(date);
      entityManager.persist(examDate);
      entityManager.persist(Factory.examSession(examDate));

      final ExamSession otherLanguage = Factory.examSession(examDate);
      otherLanguage.setLanguage("swe");
      entityManager.persist(otherLanguage);
      final ExamSession otherLevel = Factory.examSession(examDate);
      otherLevel.setLevel("YLIN");
      entityManager.persist(otherLevel);
    }
    entityManager.flush();
    entityManager.clear();

    final List<ClerkExamSessionDTO> result = clerkExamSessionService.getExamSessionsByLanguageAndLevel("fin", "PERUS");

    assertEquals(List.of(futureDate, recentDate, oldestDate), result.stream().map(ClerkExamSessionDTO::date).toList());
    final List<ClerkExamSessionSummaryDTO> summaries = clerkExamSessionService.getExamSessionSummariesByLanguageAndLevel(
      "fin",
      "PERUS"
    );
    assertEquals(
      List.of(futureDate, recentDate, oldestDate),
      summaries.stream().map(ClerkExamSessionSummaryDTO::date).toList()
    );
    assertTrue(
      summaries.stream().allMatch(session -> session.language().equals("fin") && session.level().equals("PERUS"))
    );
    assertTrue(
      result.stream().allMatch(session -> session.language().equals("fin") && session.level().equals("PERUS"))
    );
  }

  @Test
  public void testGetExamSessionSummariesUsesOneQueryWithoutRegistrations() {
    final LocalDate today = LocalDate.now();
    final ExamDate examDate = Factory.examDate();
    examDate.setExamDate(today);
    entityManager.persist(examDate);
    final ExamSession session = Factory.examSession(examDate);
    final ExamSession withoutLocation = Factory.examSession(persistTransferExamDate(today.plusDays(1)));
    final ExamSession pastSession = entityManager.persist(
      Factory.examSession(persistTransferExamDate(today.minusDays(1)))
    );
    final ExamSession otherLanguage = Factory.examSession(examDate);
    otherLanguage.setLanguage("swe");
    final ExamSession otherLevel = Factory.examSession(examDate);
    otherLevel.setLevel("KESKI");
    for (final ExamSession examSession : List.of(session, withoutLocation, otherLanguage, otherLevel)) {
      entityManager.persist(examSession);
    }
    final ExamSessionLocation finnish = Factory.examSessionLocation(session);
    final ExamSessionLocation swedish = Factory.examSessionLocation(session);
    swedish.setLang("sv");
    swedish.setName("Provplats");
    entityManager.persist(finnish);
    entityManager.persist(swedish);
    final Person person = Factory.person();
    entityManager.persist(person);
    final Registration registration = Factory.registration(person);
    registration.setExamSession(session);
    registration.setState(RegistrationState.COMPLETED);
    registration.setForm(objectMapper.createObjectNode());
    entityManager.persist(registration);
    entityManager.flush();
    entityManager.clear();

    final var statistics = entityManager
      .getEntityManager()
      .getEntityManagerFactory()
      .unwrap(SessionFactory.class)
      .getStatistics();
    statistics.setStatisticsEnabled(true);
    statistics.clear();
    try {
      final List<ClerkExamSessionSummaryDTO> results = clerkExamSessionService.getExamSessionSummariesByLanguageAndLevel(
        "fin",
        "PERUS"
      );
      assertEquals(1, statistics.getPrepareStatementCount());
      assertEquals(
        List.of(withoutLocation.getId(), session.getId(), pastSession.getId()),
        results.stream().map(ClerkExamSessionSummaryDTO::id).toList()
      );
      final ClerkExamSessionSummaryDTO result = results
        .stream()
        .filter(dto -> dto.id() == session.getId())
        .findFirst()
        .orElseThrow();
      assertEquals(examDate.getExamDate(), result.date());
      assertEquals("fin", result.language());
      assertEquals("PERUS", result.level());
      assertEquals(
        Set.of("fi", "sv"),
        result.location().stream().map(location -> location.lang()).collect(Collectors.toSet())
      );
      assertTrue(result.location().stream().allMatch(location -> "Testikatu 1".equals(location.streetAddress())));
      assertTrue(
        results
          .stream()
          .filter(dto -> dto.id() == withoutLocation.getId())
          .findFirst()
          .orElseThrow()
          .location()
          .isEmpty()
      );
      assertFalse(Hibernate.isInitialized(entityManager.find(ExamSession.class, session.getId()).getRegistrations()));
      verifyNoInteractions(onrService);
    } finally {
      statistics.setStatisticsEnabled(false);
    }
  }

  private ExamDate persistTransferExamDate(final LocalDate date) {
    final ExamDate examDate = Factory.examDate();
    examDate.setExamDate(date);
    return entityManager.persist(examDate);
  }

  @Test
  public void testGetExamSession() {
    final ExamDate examDate = Factory.examDate();
    final ExamSession examSession = Factory.examSession(examDate);
    final ExamSessionLocation location = Factory.examSessionLocation(examSession);

    entityManager.persist(examDate);
    entityManager.persist(examSession);
    entityManager.persist(location);
    entityManager.flush();
    entityManager.clear();

    final ClerkExamSessionDTO result = clerkExamSessionService.getExamSession(examSession.getId());

    assertEquals(examSession.getId(), result.id());
    assertEquals("fin", result.language());
    assertEquals("PERUS", result.level());
    assertEquals(20, result.maxParticipantsTotal());
    assertEquals("Testi Henkilö", result.contactName());
    assertEquals("testi@example.com", result.contactEmail());
    assertEquals("0401234567", result.contactPhoneNumber());
    assertEquals(LocalDate.of(2026, 6, 15), result.date());
    assertEquals(LocalDate.of(2026, 3, 1), result.registrationStartDate());
    assertEquals(LocalDate.of(2026, 5, 31), result.registrationEndDate());
    assertEquals(1, result.location().size());
    assertEquals("Testikatu 1", result.location().get(0).streetAddress());
    assertTrue(result.registrations().isEmpty());
  }

  @Test
  public void testGetExamSessionIncludesExpiredRegistrations() {
    final ExamDate examDate = Factory.examDate();
    final ExamSession examSession = Factory.examSession(examDate);
    final ExamSessionLocation location = Factory.examSessionLocation(examSession);

    entityManager.persist(examDate);
    entityManager.persist(examSession);
    entityManager.persist(location);

    final Person expiredPerson = Factory.person();
    final Registration expiredRegistration = Factory.registration(expiredPerson);
    expiredRegistration.setExamSession(examSession);
    expiredRegistration.setState(RegistrationState.EXPIRED);
    expiredRegistration.setCreatedAt(LocalDateTime.of(2026, 4, 1, 10, 0));
    expiredRegistration.setForm(objectMapper.createObjectNode().put("ssn", "010675-9981"));

    final Person completedPerson = Factory.person();
    completedPerson.setOid("1.2.3.4.6");
    final Registration completedRegistration = Factory.registration(completedPerson);
    completedRegistration.setExamSession(examSession);
    completedRegistration.setState(RegistrationState.COMPLETED);
    completedRegistration.setCreatedAt(LocalDateTime.of(2026, 4, 2, 10, 0));
    completedRegistration.setForm(objectMapper.createObjectNode().put("ssn", "020675-9982"));

    final Person neverSubmittedPerson = Factory.person();
    neverSubmittedPerson.setOid("1.2.3.4.7");
    final Registration neverSubmittedRegistration = Factory.registration(neverSubmittedPerson);
    neverSubmittedRegistration.setExamSession(examSession);
    neverSubmittedRegistration.setState(RegistrationState.EXPIRED);
    neverSubmittedRegistration.setCreatedAt(LocalDateTime.of(2026, 4, 3, 10, 0));

    entityManager.persist(expiredPerson);
    entityManager.persist(expiredRegistration);
    entityManager.persist(completedPerson);
    entityManager.persist(completedRegistration);
    entityManager.persist(neverSubmittedPerson);
    entityManager.persist(neverSubmittedRegistration);
    entityManager.flush();
    entityManager.clear();

    final ClerkExamSessionDTO result = clerkExamSessionService.getExamSession(examSession.getId());

    assertEquals(2, result.registrations().size());

    final Set<RegistrationState> states = result
      .registrations()
      .stream()
      .map(ClerkRegistrationDTO::state)
      .collect(Collectors.toSet());

    assertTrue(states.contains(RegistrationState.EXPIRED));
    assertTrue(states.contains(RegistrationState.COMPLETED));

    final boolean containsNeverSubmittedPerson = result
      .registrations()
      .stream()
      .anyMatch(r -> r.person().oid().equals(neverSubmittedPerson.getOid()));

    assertFalse(containsNeverSubmittedPerson);
  }

  @Test
  public void testGetExamSessionResolvesSsnFromOnr() throws Exception {
    final ExamDate examDate = Factory.examDate();
    final ExamSession examSession = Factory.examSession(examDate);
    final ExamSessionLocation location = Factory.examSessionLocation(examSession);

    entityManager.persist(examDate);
    entityManager.persist(examSession);
    entityManager.persist(location);

    final Person person = Factory.person();
    final Registration registration = Factory.registration(person);
    registration.setExamSession(examSession);
    registration.setState(RegistrationState.COMPLETED);
    registration.setCreatedAt(LocalDateTime.of(2026, 4, 2, 10, 0));
    registration.setForm(objectMapper.createObjectNode().put("ssn", "020675-9982"));

    entityManager.persist(person);
    entityManager.persist(registration);
    entityManager.flush();
    entityManager.clear();

    final PersonalDataDTO personalDataDTO = new PersonalDataDTO();
    personalDataDTO.setOidHenkilo(person.getOid());
    personalDataDTO.setIdentityNumber("SSN-FROM-ONR");
    when(onrService.listPersonDetails(any())).thenReturn(List.of(personalDataDTO));

    final ClerkExamSessionDTO result = clerkExamSessionService.getExamSession(examSession.getId());

    assertEquals(1, result.registrations().size());
    assertEquals("SSN-FROM-ONR", result.registrations().get(0).person().socialSecurityNumber());
  }

  @Test
  public void testUpdateExamSession() {
    final ExamDate examDate = Factory.examDate();
    final ExamSession examSession = Factory.examSession(examDate);
    final ExamSessionLocation location = Factory.examSessionLocation(examSession);

    entityManager.persist(examDate);
    entityManager.persist(examSession);
    entityManager.persist(location);
    entityManager.flush();
    entityManager.clear();

    final ClerkExamSessionLocationCreateDTO locationDTO = ClerkExamSessionLocationCreateDTO
      .builder()
      .lang("fi")
      .name("Testipaikka")
      .streetAddress("Uusi katu 2")
      .postalCode("00200")
      .city("Espoo")
      .build();

    final ClerkExamSessionUpdateDTO updateDTO = ClerkExamSessionUpdateDTO
      .builder()
      .language("deu")
      .level("KESKI")
      .maxParticipantsTotal(30)
      .location(List.of(locationDTO))
      .contactName("Uusi Henkilö")
      .contactEmail("uusi@example.com")
      .contactPhoneNumber("0509876543")
      .build();

    final ClerkExamSessionDTO result = clerkExamSessionService.updateExamSession(examSession.getId(), updateDTO);

    assertEquals("deu", result.language());
    assertEquals("KESKI", result.level());
    assertEquals(30, result.maxParticipantsTotal());
    assertEquals("Uusi Henkilö", result.contactName());
    assertEquals("uusi@example.com", result.contactEmail());
    assertEquals("0509876543", result.contactPhoneNumber());
    assertEquals(1, result.location().size());
    assertEquals("Uusi katu 2", result.location().get(0).streetAddress());
    assertEquals("00200", result.location().get(0).zip());
    assertEquals("Espoo", result.location().get(0).postOffice());
  }

  private ClerkExamSessionCreateDTO examSessionCreateDTO(
    final ExamSessionType type,
    final String startTimeReadListen,
    final String startTimeSpeakWrite
  ) {
    final var organizer = entityManager.persist(Factory.organizer());
    final ExamDate examDate = Factory.examDate();
    examDate.setExamType(type);
    entityManager.persist(examDate);

    return ClerkExamSessionCreateDTO
      .builder()
      .organizerOid(organizer.getOid())
      .officeOid(organizer.getOid())
      .examDateId(examDate.getId())
      .language("fin")
      .level("KESKI")
      .type(type)
      .maxParticipantsTotal(20)
      .maxParticipantsReadListen(10)
      .maxParticipantsSpeakWrite(10)
      .startTimeReadListen(startTimeReadListen)
      .startTimeSpeakWrite(startTimeSpeakWrite)
      .contactName("Testi Henkilö")
      .contactEmail("testi@example.com")
      .contactPhoneNumber("0401234567")
      .build();
  }

  private ExamSession persistPartialExamSession(final String startTimeReadListen, final String startTimeSpeakWrite) {
    final ExamDate examDate = Factory.examDate();
    examDate.setExamType(ExamSessionType.READ_SPEAK);
    final ExamSession examSession = Factory.examSession(examDate);
    examSession.setType(ExamSessionType.READ_SPEAK);
    examSession.setMaxParticipantsReadListen(10);
    examSession.setMaxParticipantsSpeakWrite(10);
    examSession.setStartTimeReadListen(startTimeReadListen);
    examSession.setStartTimeSpeakWrite(startTimeSpeakWrite);

    entityManager.persist(examDate);
    entityManager.persist(examSession);
    entityManager.flush();
    entityManager.clear();

    return examSession;
  }

  private static ClerkExamSessionUpdateDTO partialExamSessionUpdateDTO(
    final String startTimeReadListen,
    final String startTimeSpeakWrite
  ) {
    return ClerkExamSessionUpdateDTO
      .builder()
      .maxParticipantsTotal(20)
      .maxParticipantsReadListen(10)
      .maxParticipantsSpeakWrite(10)
      .startTimeReadListen(startTimeReadListen)
      .startTimeSpeakWrite(startTimeSpeakWrite)
      .contactName("Testi Henkilö")
      .contactEmail("testi@example.com")
      .contactPhoneNumber("0401234567")
      .build();
  }

  @ParameterizedTest
  @CsvSource(
    {
      "READ_SPEAK, 08:00, 14:00",
      "READ_SPEAK, 13:00, 16:00",
      "READ_SPEAK, 15:00, 15:30",
      "LISTEN_WRITE, 18:00, 14:00",
      "LISTEN_WRITE, 10:15, 15:45",
    }
  )
  public void testCreateExamSessionAllowsStartTimesWithinAllowedTimes(
    final ExamSessionType type,
    final String startTimeReadListen,
    final String startTimeSpeakWrite
  ) {
    final ClerkExamSessionDTO result = clerkExamSessionService.createExamSession(
      examSessionCreateDTO(type, startTimeReadListen, startTimeSpeakWrite)
    );

    assertEquals(type, result.type());
    assertEquals(startTimeReadListen, result.startTimeReadListen());
    assertEquals(startTimeSpeakWrite, result.startTimeSpeakWrite());
  }

  @ParameterizedTest
  @CsvSource(
    {
      // Outside the allowed times. 14:00 and 16:01 are the times of the local reproduction.
      "READ_SPEAK, 14:00, 16:01",
      "READ_SPEAK, 07:59, 14:00",
      "READ_SPEAK, 13:01, 14:00",
      "READ_SPEAK, 14:59, 14:00",
      "READ_SPEAK, 18:01, 14:00",
      "LISTEN_WRITE, 08:00, 13:59",
      "LISTEN_WRITE, 08:00, 16:01",
      // Missing
      "READ_SPEAK, , 14:00",
      "READ_SPEAK, 08:00, ",
      "READ_SPEAK, '', 14:00",
      // Not HH:mm
      "READ_SPEAK, 9:00, 14:00",
      "READ_SPEAK, 09.00, 14:00",
      "READ_SPEAK, 24:00, 14:00",
      "READ_SPEAK, 09:00:00, 14:00",
      "READ_SPEAK, 08:00, ' 14:00'",
    }
  )
  public void testCreateExamSessionRefusesStartTimesOutsideAllowedTimes(
    final ExamSessionType type,
    final String startTimeReadListen,
    final String startTimeSpeakWrite
  ) {
    final ClerkExamSessionCreateDTO dto = examSessionCreateDTO(type, startTimeReadListen, startTimeSpeakWrite);

    final APIException ex = assertThrows(APIException.class, () -> clerkExamSessionService.createExamSession(dto));

    assertEquals(APIExceptionType.EXAM_SESSION_START_TIME_NOT_ALLOWED, ex.getExceptionType());
    assertEquals(0, examSessionRepository.count());
  }

  @Test
  public void testCreateExamSessionDoesNotCheckStartTimesOfFullExamSession() {
    final ClerkExamSessionDTO result = clerkExamSessionService.createExamSession(
      examSessionCreateDTO(ExamSessionType.FULL, null, null)
    );

    assertEquals(ExamSessionType.FULL, result.type());
    assertNull(result.startTimeReadListen());
    assertNull(result.startTimeSpeakWrite());
  }

  @Test
  public void testUpdateExamSessionAllowsStartTimesWithinAllowedTimes() {
    final ExamSession examSession = persistPartialExamSession("08:00", "14:00");

    final ClerkExamSessionDTO result = clerkExamSessionService.updateExamSession(
      examSession.getId(),
      partialExamSessionUpdateDTO("17:30", "16:00")
    );

    assertEquals("17:30", result.startTimeReadListen());
    assertEquals("16:00", result.startTimeSpeakWrite());
  }

  @Test
  public void testUpdateExamSessionRefusesStartTimeOutsideAllowedTimes() {
    final ExamSession examSession = persistPartialExamSession("08:00", "14:00");
    // The type in the request is not used: the check goes by the saved type
    final ClerkExamSessionUpdateDTO dto = ClerkExamSessionUpdateDTO
      .builder()
      .type(ExamSessionType.FULL)
      .maxParticipantsTotal(20)
      .maxParticipantsReadListen(10)
      .maxParticipantsSpeakWrite(10)
      .startTimeReadListen("08:00")
      .startTimeSpeakWrite("16:01")
      .build();

    final APIException ex = assertThrows(
      APIException.class,
      () -> clerkExamSessionService.updateExamSession(examSession.getId(), dto)
    );

    assertEquals(APIExceptionType.EXAM_SESSION_START_TIME_NOT_ALLOWED, ex.getExceptionType());
    entityManager.clear();
    assertEquals("14:00", entityManager.find(ExamSession.class, examSession.getId()).getStartTimeSpeakWrite());
  }

  @Test
  public void testUpdateExamSessionRefusesStartTimesSavedBeforeTheCheck() {
    // Saved before the check existed, e.g. the local reproduction of OPHKIOS-486
    final ExamSession examSession = persistPartialExamSession("14:00", "16:01");

    final APIException ex = assertThrows(
      APIException.class,
      () ->
        clerkExamSessionService.updateExamSession(examSession.getId(), partialExamSessionUpdateDTO("14:00", "16:01"))
    );

    assertEquals(APIExceptionType.EXAM_SESSION_START_TIME_NOT_ALLOWED, ex.getExceptionType());
  }

  @Test
  public void testGetExamSessionQueuePositionsForFullExamSession() {
    final ExamDate examDate = Factory.examDate();
    final ExamSession examSession = Factory.examSession(examDate);
    final ExamSessionLocation location = Factory.examSessionLocation(examSession);

    examSession.setMaxParticipants(1);

    entityManager.persist(examDate);
    entityManager.persist(examSession);
    entityManager.persist(location);

    final Person person1 = Factory.person();
    final Person person2 = Factory.person();
    person2.setOid("1.2.3.4.6");
    final Person admissionPerson = Factory.person();
    admissionPerson.setOid("1.2.3.4.7");

    entityManager.persist(person1);
    entityManager.persist(person2);
    entityManager.persist(admissionPerson);

    final Registration queue1 = Factory.registration(person1);
    queue1.setExamSession(examSession);
    queue1.setState(RegistrationState.SUBMITTED);
    queue1.setKind(RegistrationKind.QUEUE);
    queue1.setPartialExamType(PartialExamType.ALL_PARTS);
    queue1.setCreatedAt(LocalDateTime.of(2026, 4, 1, 10, 0));
    queue1.setForm(objectMapper.createObjectNode());

    final Registration queue2 = Factory.registration(person2);
    queue2.setExamSession(examSession);
    queue2.setState(RegistrationState.SUBMITTED);
    queue2.setKind(RegistrationKind.QUEUE);
    queue2.setPartialExamType(PartialExamType.ALL_PARTS);
    queue2.setCreatedAt(LocalDateTime.of(2026, 4, 2, 10, 0));
    queue2.setForm(objectMapper.createObjectNode());

    final Registration admission = Factory.registration(admissionPerson);
    admission.setExamSession(examSession);
    admission.setState(RegistrationState.COMPLETED);
    admission.setKind(RegistrationKind.ADMISSION);
    admission.setPartialExamType(PartialExamType.ALL_PARTS);
    admission.setCreatedAt(LocalDateTime.of(2026, 3, 15, 10, 0));
    admission.setForm(objectMapper.createObjectNode());

    entityManager.persist(admission);
    entityManager.persist(queue1);
    entityManager.persist(queue2);
    entityManager.flush();
    entityManager.clear();

    final ClerkExamSessionDTO result = clerkExamSessionService.getExamSession(examSession.getId());

    final Map<Long, ClerkRegistrationDTO> byId = result
      .registrations()
      .stream()
      .collect(Collectors.toMap(ClerkRegistrationDTO::id, Function.identity()));

    assertEquals(1L, byId.get(queue1.getId()).queuePosition());
    assertEquals(2L, byId.get(queue2.getId()).queuePosition());
    assertEquals(null, byId.get(admission.getId()).queuePosition());
  }

  @Test
  public void testGetExamSessionQueuePositionsForPartialExamSession() {
    final ExamDate examDate = Factory.examDate();
    final ExamSession examSession = Factory.examSession(examDate);
    examSession.setType(ExamSessionType.READ_SPEAK);
    examSession.setMaxParticipants(1);
    examSession.setMaxParticipantsReadListen(1);
    examSession.setMaxParticipantsSpeakWrite(1);
    final ExamSessionLocation location = Factory.examSessionLocation(examSession);

    entityManager.persist(examDate);
    entityManager.persist(examSession);
    entityManager.persist(location);

    final Person person0 = Factory.person();
    final Person person1 = Factory.person();
    person0.setOid("1.2.3.4.6");
    final Person person2 = Factory.person();
    person2.setOid("1.2.3.4.7");
    final Person person3 = Factory.person();
    person3.setOid("1.2.3.4.8");

    entityManager.persist(person0);
    entityManager.persist(person1);
    entityManager.persist(person2);
    entityManager.persist(person3);

    final Registration admission = Factory.registration(person0);
    admission.setExamSession(examSession);
    admission.setState(RegistrationState.SUBMITTED);
    admission.setKind(RegistrationKind.ADMISSION);
    admission.setPartialExamType(PartialExamType.ALL_PARTS);
    admission.setCreatedAt(LocalDateTime.of(2026, 4, 1, 9, 0));
    admission.setForm(objectMapper.createObjectNode());

    final Registration queueRead = Factory.registration(person1);
    queueRead.setExamSession(examSession);
    queueRead.setState(RegistrationState.SUBMITTED);
    queueRead.setKind(RegistrationKind.QUEUE);
    queueRead.setPartialExamType(PartialExamType.READ);
    queueRead.setCreatedAt(LocalDateTime.of(2026, 4, 1, 10, 0));
    queueRead.setForm(objectMapper.createObjectNode());

    final Registration queueSpeak1 = Factory.registration(person2);
    queueSpeak1.setExamSession(examSession);
    queueSpeak1.setState(RegistrationState.SUBMITTED);
    queueSpeak1.setKind(RegistrationKind.QUEUE);
    queueSpeak1.setPartialExamType(PartialExamType.SPEAK);
    queueSpeak1.setCreatedAt(LocalDateTime.of(2026, 4, 1, 11, 0));
    queueSpeak1.setForm(objectMapper.createObjectNode());

    final Registration queueSpeak2 = Factory.registration(person3);
    queueSpeak2.setExamSession(examSession);
    queueSpeak2.setState(RegistrationState.SUBMITTED);
    queueSpeak2.setKind(RegistrationKind.QUEUE);
    queueSpeak2.setPartialExamType(PartialExamType.SPEAK);
    queueSpeak2.setCreatedAt(LocalDateTime.of(2026, 4, 2, 10, 0));
    queueSpeak2.setForm(objectMapper.createObjectNode());

    entityManager.persist(admission);
    entityManager.persist(queueRead);
    entityManager.persist(queueSpeak1);
    entityManager.persist(queueSpeak2);
    entityManager.flush();
    entityManager.clear();

    final ClerkExamSessionDTO result = clerkExamSessionService.getExamSession(examSession.getId());

    final Map<Long, ClerkRegistrationDTO> byId = result
      .registrations()
      .stream()
      .collect(Collectors.toMap(ClerkRegistrationDTO::id, Function.identity()));

    assertEquals(1L, byId.get(queueRead.getId()).queuePosition());
    assertEquals(1L, byId.get(queueSpeak1.getId()).queuePosition());
    assertEquals(2L, byId.get(queueSpeak2.getId()).queuePosition());
    assertNull(byId.get(admission.getId()).queuePosition());
  }

  private ExamSession persistExamSession(final int maxParticipants) {
    final ExamDate examDate = Factory.examDate();
    final ExamSession examSession = Factory.examSession(examDate);
    examSession.setMaxParticipants(maxParticipants);

    entityManager.persist(examDate);
    entityManager.persist(examSession);

    return examSession;
  }

  // oid null: registration without a person. form null: registration without a form.
  private Registration persistRegistration(
    final ExamSession examSession,
    final String oid,
    final RegistrationState state,
    final RegistrationKind kind,
    final LocalDateTime createdAt,
    final ObjectNode form
  ) {
    Person person = null;
    if (oid != null) {
      person = Factory.person();
      person.setOid(oid);
      entityManager.persist(person);
    }

    final Registration registration = Factory.registration(person);
    registration.setExamSession(examSession);
    registration.setState(state);
    registration.setKind(kind);
    registration.setCreatedAt(createdAt);
    registration.setForm(form);
    entityManager.persist(registration);

    return registration;
  }

  private Workbook downloadExcel(final ExamSession examSession) throws Exception {
    entityManager.flush();
    entityManager.clear();

    final MockHttpServletResponse response = new MockHttpServletResponse();
    clerkExamSessionService
      .getExamSessionExcel(examSession.getId())
      .render(Map.of(), new MockHttpServletRequest(), response);

    return new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()));
  }

  private static List<String> getOids(final Sheet sheet) {
    return IntStream
      .rangeClosed(1, sheet.getLastRowNum())
      .mapToObj(i -> sheet.getRow(i).getCell(0).getStringCellValue())
      .toList();
  }

  @Test
  public void testGetExamSessionExcelCreatesSheetsAndHeaders() throws Exception {
    final ExamSession examSession = persistExamSession(20);

    try (final Workbook workbook = downloadExcel(examSession)) {
      assertEquals(4, workbook.getNumberOfSheets());
      assertEquals("Ilmoittautuneet", workbook.getSheetName(0));
      assertEquals("Jonossa", workbook.getSheetName(1));
      assertEquals("Maksanut ja peruttu", workbook.getSheetName(2));
      assertEquals("Peruttu tai erääntynyt", workbook.getSheetName(3));

      final Row header = workbook.getSheetAt(0).getRow(0);
      assertEquals("Hetu", header.getCell(3).getStringCellValue());
      assertEquals("Osakoe / Koe", header.getCell(6).getStringCellValue());
      assertEquals("Alkuperäinen tutkintopäivä", header.getCell(16).getStringCellValue());
      assertEquals(17, header.getLastCellNum());
    }
  }

  @Test
  public void testGetExamSessionExcelWritesRegistrationRow() throws Exception {
    final ExamSession examSession = persistExamSession(20);
    persistRegistration(
      examSession,
      "1.2.3.4.5",
      RegistrationState.COMPLETED,
      RegistrationKind.ADMISSION,
      LocalDateTime.of(2026, 4, 1, 10, 0),
      objectMapper.createObjectNode().put("birthdate", "1990-01-01")
    );

    final PersonalDataDTO personalDataDTO = new PersonalDataDTO();
    personalDataDTO.setOidHenkilo("1.2.3.4.5");
    personalDataDTO.setIdentityNumber("010190-9981");
    when(onrService.listPersonDetails(any())).thenReturn(List.of(personalDataDTO));

    try (final Workbook workbook = downloadExcel(examSession)) {
      final Row row = workbook.getSheetAt(0).getRow(1);
      assertEquals("1.2.3.4.5", row.getCell(0).getStringCellValue());
      assertEquals("010190-9981", row.getCell(3).getStringCellValue());
      assertEquals("1990-01-01", row.getCell(4).getStringCellValue());
      assertEquals("Maksanut", row.getCell(5).getStringCellValue());
      assertEquals("Koko tutkinto", row.getCell(6).getStringCellValue());
    }
  }

  @Test
  public void testGetExamSessionExcelKeepsCancelledQueueRegistrationOnQueueSheet() throws Exception {
    // The database allows queue registrations only to a full exam session, so the admission goes first
    final ExamSession examSession = persistExamSession(1);
    persistRegistration(
      examSession,
      "1.2.3.4.5",
      RegistrationState.COMPLETED,
      RegistrationKind.ADMISSION,
      LocalDateTime.of(2026, 4, 1, 10, 0),
      objectMapper.createObjectNode()
    );
    persistRegistration(
      examSession,
      "1.2.3.4.6",
      RegistrationState.CANCELLED,
      RegistrationKind.QUEUE,
      LocalDateTime.of(2026, 4, 2, 10, 0),
      objectMapper.createObjectNode()
    );
    persistRegistration(
      examSession,
      "1.2.3.4.7",
      RegistrationState.SUBMITTED,
      RegistrationKind.QUEUE,
      LocalDateTime.of(2026, 4, 3, 10, 0),
      objectMapper.createObjectNode()
    );

    try (final Workbook workbook = downloadExcel(examSession)) {
      // Registrations still in the queue come before cancelled ones
      final Sheet queue = workbook.getSheetAt(1);
      assertEquals(List.of("1.2.3.4.7", "1.2.3.4.6"), getOids(queue));
      assertEquals("Jonossa", queue.getRow(1).getCell(5).getStringCellValue());
      assertEquals("Jonotus peruttu", queue.getRow(2).getCell(5).getStringCellValue());

      assertEquals(List.of("1.2.3.4.5"), getOids(workbook.getSheetAt(0)));
      assertEquals(List.of(), getOids(workbook.getSheetAt(2)));
      assertEquals(List.of(), getOids(workbook.getSheetAt(3)));
    }
  }

  @Test
  public void testGetExamSessionExcelLeavesOutUnfinishedRegistrations() throws Exception {
    final ExamSession examSession = persistExamSession(20);
    persistRegistration(
      examSession,
      "1.2.3.4.5",
      RegistrationState.COMPLETED,
      RegistrationKind.ADMISSION,
      LocalDateTime.of(2026, 4, 1, 10, 0),
      objectMapper.createObjectNode()
    );
    // Started, never submitted
    persistRegistration(
      examSession,
      "1.2.3.4.6",
      RegistrationState.STARTED,
      RegistrationKind.ADMISSION,
      LocalDateTime.of(2026, 4, 2, 10, 0),
      objectMapper.createObjectNode()
    );
    // Expired before it was submitted, so it has a person but no form
    persistRegistration(
      examSession,
      "1.2.3.4.7",
      RegistrationState.EXPIRED,
      RegistrationKind.ADMISSION,
      LocalDateTime.of(2026, 4, 3, 10, 0),
      null
    );
    // Cancelled before it was submitted. Submitting saves the form and the person together, so a
    // registration without a person never has a form: the form check leaves this one out.
    persistRegistration(
      examSession,
      null,
      RegistrationState.CANCELLED,
      RegistrationKind.ADMISSION,
      LocalDateTime.of(2026, 4, 4, 10, 0),
      null
    );

    try (final Workbook workbook = downloadExcel(examSession)) {
      final List<String> oids = IntStream
        .range(0, workbook.getNumberOfSheets())
        .mapToObj(i -> getOids(workbook.getSheetAt(i)))
        .flatMap(List::stream)
        .toList();

      assertEquals(List.of("1.2.3.4.5"), oids);
    }
  }
}
