package fi.oph.yki.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import fi.oph.yki.Factory;
import fi.oph.yki.PostgresTestcontainerConfig;
import fi.oph.yki.api.dto.IntegrationAssistanceDecision;
import fi.oph.yki.api.dto.PublicIntegrationAssistanceDecisionDTO;
import fi.oph.yki.api.dto.oauth2.EvaluationStateError;
import fi.oph.yki.api.dto.oauth2.IntegrationAssistanceStatusDTO;
import fi.oph.yki.api.dto.oauth2.IntegrationAssistanceStatusErrorDTO;
import fi.oph.yki.api.dto.oauth2.IntegrationAssistanceStatusesDTO;
import fi.oph.yki.api.dto.oauth2.IntegrationAssistanceStatusesResponseDTO;
import fi.oph.yki.api.dto.oauth2.RegistrationIdentificationDTO;
import fi.oph.yki.audit.AuditService;
import fi.oph.yki.audit.YkiOperation;
import fi.oph.yki.audit.dto.IntegrationAssistanceCheckAuditDTO;
import fi.oph.yki.audit.dto.IntegrationAssistanceCheckResult;
import fi.oph.yki.model.ExamDate;
import fi.oph.yki.model.ExamSession;
import fi.oph.yki.model.FreeRegistration;
import fi.oph.yki.model.Person;
import fi.oph.yki.model.Registration;
import fi.oph.yki.model.type.FreeRegistrationSource;
import fi.oph.yki.model.type.FreeRegistrationType;
import fi.oph.yki.model.type.PartialExamType;
import fi.oph.yki.model.type.RegistrationKind;
import fi.oph.yki.model.type.RegistrationState;
import fi.oph.yki.onr.OnrService;
import fi.oph.yki.onr.dto.PersonalDataDTO;
import fi.oph.yki.repository.FreeRegistrationRepository;
import fi.oph.yki.repository.PersonRepository;
import fi.oph.yki.repository.RegistrationRepository;
import fi.oph.yki.service.keha.KehaClient;
import fi.oph.yki.service.keha.KehaDecision;
import fi.oph.yki.service.keha.KehaException;
import fi.oph.yki.util.exception.APIException;
import fi.oph.yki.util.exception.APIExceptionType;
import jakarta.annotation.Resource;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;

@WithMockUser
@DataJpaTest
@ActiveProfiles("test-postgres")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestcontainerConfig.class)
public class IntegrationAssistanceServiceTest {

  private static final String SSN = "010170-999R";

  @Resource
  private FreeRegistrationRepository freeRegistrationRepository;

  @Resource
  private PersonRepository personRepository;

  @Resource
  private RegistrationRepository registrationRepository;

  @MockitoBean
  private AuditService auditService;

  @Resource
  private TestEntityManager entityManager;

  private OnrService onrService;
  private KehaClient kehaClient;
  private IntegrationAssistanceService integrationAssistanceService;

  private Person person;
  private ExamDate examDate;

  @BeforeEach
  public void setup() throws Exception {
    onrService = mock(OnrService.class);
    kehaClient = mock(KehaClient.class);
    integrationAssistanceService =
      new IntegrationAssistanceService(
        new FreeRegistrationService(freeRegistrationRepository, auditService),
        freeRegistrationRepository,
        personRepository,
        registrationRepository,
        onrService,
        kehaClient,
        auditService
      );
    ReflectionTestUtils.setField(integrationAssistanceService, "enabled", true);

    person = Factory.person();
    examDate = Factory.examDate();
    entityManager.persist(person);
    entityManager.persist(examDate);

    final PersonalDataDTO personalData = new PersonalDataDTO();
    personalData.setOidHenkilo(person.getOid());
    personalData.setIdentityNumber(SSN);
    when(onrService.getPersonalData(person.getOid())).thenReturn(personalData);
  }

  @Test
  public void testEligibleCreatesFreeRegistration() {
    final Registration registration = persistRegistration(
      persistExamSession("KESKI", "fin"),
      RegistrationState.STARTED
    );
    when(kehaClient.checkEligibility(eq(SSN), any(UUID.class), any(UUID.class))).thenReturn(KehaDecision.ELIGIBLE);

    final PublicIntegrationAssistanceDecisionDTO result = integrationAssistanceService.decide(registration);

    assertEquals(IntegrationAssistanceDecision.FREE, result.decision());
    assertFalse(result.otherPartialExamRegistered());
    final FreeRegistration freeRegistration = freeRegistrationRepository.findByRegistration(registration).orElseThrow();
    assertEquals(freeRegistration.getId(), result.freeRegistrationId());
    assertEquals(FreeRegistrationSource.OTHER, freeRegistration.getSource());
    assertEquals(FreeRegistrationType.IntegrationAssistance, freeRegistration.getType());
    verify(auditService).logCreate(eq(YkiOperation.CREATE_FREE_REGISTRATION), eq(freeRegistration.getId()), any());

    final ArgumentCaptor<UUID> personUuid = ArgumentCaptor.forClass(UUID.class);
    final ArgumentCaptor<UUID> correlationId = ArgumentCaptor.forClass(UUID.class);
    verify(kehaClient).checkEligibility(eq(SSN), personUuid.capture(), correlationId.capture());
    final IntegrationAssistanceCheckAuditDTO check = auditedCheck(registration);
    assertEquals(IntegrationAssistanceCheckResult.ELIGIBLE, check.result());
    assertEquals(personUuid.getValue().toString(), check.personUuid());
    assertEquals(correlationId.getValue().toString(), check.correlationId());
    assertNull(check.errorDetail());

    entityManager.flush();
    entityManager.clear();
    assertEquals(personUuid.getValue(), personRepository.getByOid(person.getOid()).getUuid());
  }

  @Test
  public void testExistingPersonUuidIsReused() {
    final UUID existingUuid = UUID.randomUUID();
    person.setUuid(existingUuid);
    final Registration registration = persistRegistration(
      persistExamSession("KESKI", "fin"),
      RegistrationState.STARTED
    );
    when(kehaClient.checkEligibility(eq(SSN), any(UUID.class), any(UUID.class))).thenReturn(KehaDecision.NOT_ELIGIBLE);

    integrationAssistanceService.decide(registration);

    verify(kehaClient).checkEligibility(eq(SSN), eq(existingUuid), any(UUID.class));
    assertEquals(existingUuid.toString(), auditedCheck(registration).personUuid());
    assertEquals(existingUuid, person.getUuid());
  }

  @Test
  public void testPersonUuidCreatedOnceAcrossChecks() {
    final Registration first = persistRegistration(persistExamSession("KESKI", "fin"), RegistrationState.STARTED);
    final Registration second = persistRegistration(persistExamSession("KESKI", "swe"), RegistrationState.STARTED);
    when(kehaClient.checkEligibility(eq(SSN), any(UUID.class), any(UUID.class))).thenReturn(KehaDecision.NOT_ELIGIBLE);

    integrationAssistanceService.decide(first);
    final UUID createdUuid = person.getUuid();
    integrationAssistanceService.decide(second);

    assertNotNull(createdUuid);
    assertEquals(createdUuid, person.getUuid());
    verify(kehaClient, times(2)).checkEligibility(eq(SSN), eq(createdUuid), any(UUID.class));
  }

  @Test
  public void testEligibleForSwedish() {
    final Registration registration = persistRegistration(
      persistExamSession("KESKI", "swe"),
      RegistrationState.STARTED
    );
    when(kehaClient.checkEligibility(eq(SSN), any(UUID.class), any(UUID.class))).thenReturn(KehaDecision.ELIGIBLE);

    assertEquals(IntegrationAssistanceDecision.FREE, integrationAssistanceService.decide(registration).decision());
  }

  @Test
  public void testNotEligible() {
    final Registration registration = persistRegistration(
      persistExamSession("KESKI", "fin"),
      RegistrationState.STARTED
    );
    when(kehaClient.checkEligibility(eq(SSN), any(UUID.class), any(UUID.class))).thenReturn(KehaDecision.NOT_ELIGIBLE);

    final PublicIntegrationAssistanceDecisionDTO result = integrationAssistanceService.decide(registration);

    assertEquals(IntegrationAssistanceDecision.NOT_ELIGIBLE, result.decision());
    assertNull(result.freeRegistrationId());
    assertTrue(freeRegistrationRepository.findByRegistration(registration).isEmpty());
    assertEquals(IntegrationAssistanceCheckResult.NOT_ELIGIBLE, auditedCheck(registration).result());
    verify(auditService, never()).logCreate(eq(YkiOperation.CREATE_FREE_REGISTRATION), anyLong(), any());
  }

  @Test
  public void testKehaFailureIsUnavailable() {
    final Registration registration = persistRegistration(
      persistExamSession("KESKI", "fin"),
      RegistrationState.STARTED
    );
    when(kehaClient.checkEligibility(eq(SSN), any(UUID.class), any(UUID.class)))
      .thenThrow(new IllegalStateException("boom"));

    final PublicIntegrationAssistanceDecisionDTO result = integrationAssistanceService.decide(registration);

    assertEquals(IntegrationAssistanceDecision.UNAVAILABLE, result.decision());
    assertTrue(freeRegistrationRepository.findByRegistration(registration).isEmpty());
    final IntegrationAssistanceCheckAuditDTO check = auditedCheck(registration);
    assertEquals(IntegrationAssistanceCheckResult.ERROR, check.result());
    assertEquals("KEHA: IllegalStateException", check.errorDetail());
  }

  @Test
  public void testKehaErrorDetailIsAudited() {
    final Registration registration = persistRegistration(
      persistExamSession("KESKI", "fin"),
      RegistrationState.STARTED
    );
    when(kehaClient.checkEligibility(eq(SSN), any(UUID.class), any(UUID.class)))
      .thenThrow(new KehaException("HTTP 503", true));

    final PublicIntegrationAssistanceDecisionDTO result = integrationAssistanceService.decide(registration);

    assertEquals(IntegrationAssistanceDecision.UNAVAILABLE, result.decision());
    final IntegrationAssistanceCheckAuditDTO check = auditedCheck(registration);
    assertEquals("KEHA: HTTP 503", check.errorDetail());
    assertNotNull(check.correlationId());
  }

  @Test
  public void testEachCheckHasOwnCorrelationId() {
    final Registration first = persistRegistration(persistExamSession("KESKI", "fin"), RegistrationState.STARTED);
    final Registration second = persistRegistration(persistExamSession("KESKI", "swe"), RegistrationState.STARTED);
    when(kehaClient.checkEligibility(eq(SSN), any(UUID.class), any(UUID.class))).thenReturn(KehaDecision.NOT_ELIGIBLE);

    integrationAssistanceService.decide(first);
    integrationAssistanceService.decide(second);

    final ArgumentCaptor<UUID> correlationIds = ArgumentCaptor.forClass(UUID.class);
    verify(kehaClient, times(2)).checkEligibility(eq(SSN), any(UUID.class), correlationIds.capture());
    assertNotEquals(correlationIds.getAllValues().get(0), correlationIds.getAllValues().get(1));
  }

  @Test
  public void testOnrFailureIsUnavailable() throws Exception {
    final Registration registration = persistRegistration(
      persistExamSession("KESKI", "fin"),
      RegistrationState.STARTED
    );
    when(onrService.getPersonalData(person.getOid()))
      .thenThrow(new RuntimeException("Unexpected status code from ONR"));

    final PublicIntegrationAssistanceDecisionDTO result = integrationAssistanceService.decide(registration);

    assertEquals(IntegrationAssistanceDecision.UNAVAILABLE, result.decision());
    final IntegrationAssistanceCheckAuditDTO check = auditedCheck(registration);
    assertEquals(IntegrationAssistanceCheckResult.ERROR, check.result());
    assertEquals("ONR: RuntimeException", check.errorDetail());
    verifyNoInteractions(kehaClient);
  }

  @Test
  public void testMissingIdentityNumberIsUnavailable() throws Exception {
    final Registration registration = persistRegistration(
      persistExamSession("KESKI", "fin"),
      RegistrationState.STARTED
    );
    final PersonalDataDTO personalData = new PersonalDataDTO();
    personalData.setOidHenkilo(person.getOid());
    when(onrService.getPersonalData(person.getOid())).thenReturn(personalData);

    final PublicIntegrationAssistanceDecisionDTO result = integrationAssistanceService.decide(registration);

    assertEquals(IntegrationAssistanceDecision.UNAVAILABLE, result.decision());
    assertEquals("ONR: identity number missing", auditedCheck(registration).errorDetail());
    verifyNoInteractions(kehaClient);
  }

  @Test
  public void testRepeatedCallReturnsExistingFreeRegistration() {
    final Registration registration = persistRegistration(
      persistExamSession("KESKI", "fin"),
      RegistrationState.STARTED
    );
    final FreeRegistration existing = persistIntegrationAssistanceFreeRegistration(registration);

    final PublicIntegrationAssistanceDecisionDTO result = integrationAssistanceService.decide(registration);

    assertEquals(IntegrationAssistanceDecision.FREE, result.decision());
    assertEquals(existing.getId(), result.freeRegistrationId());
    verifyNoInteractions(kehaClient, auditService);
  }

  @Test
  public void testUsedInOtherCompletedExamSession() {
    assertAlreadyUsedByOtherExamSession(RegistrationState.COMPLETED, RegistrationKind.ADMISSION);
  }

  @Test
  public void testReservedByOtherStartedExamSession() {
    assertAlreadyUsedByOtherExamSession(RegistrationState.STARTED, RegistrationKind.ADMISSION);
  }

  @Test
  public void testReservedByOtherQueuedExamSession() {
    assertAlreadyUsedByOtherExamSession(RegistrationState.SUBMITTED, RegistrationKind.QUEUE);
  }

  @Test
  public void testCancelledOtherExamSessionDoesNotCount() {
    assertOtherExamSessionDoesNotCount(RegistrationState.PAID_AND_CANCELLED, FreeRegistrationSource.OTHER);
  }

  @Test
  public void testExpiredOtherExamSessionDoesNotCount() {
    assertOtherExamSessionDoesNotCount(RegistrationState.EXPIRED, FreeRegistrationSource.OTHER);
  }

  @Test
  public void testKoskiFreeRegistrationInOtherExamSessionDoesNotCount() {
    assertOtherExamSessionDoesNotCount(RegistrationState.COMPLETED, FreeRegistrationSource.KOSKI);
  }

  @Test
  public void testSecondPartialExamIsFreeWithoutNewCheck() {
    assertSecondPartialExamIsFreeWithoutNewCheck(RegistrationState.COMPLETED);
  }

  @Test
  public void testSecondPartialExamIsFreeWithoutNewCheckWhenFirstIsStarted() {
    assertSecondPartialExamIsFreeWithoutNewCheck(RegistrationState.STARTED);
  }

  @Test
  public void testPaidOtherPartialExamIsRegisteredButChecked() {
    final ExamSession examSession = persistExamSession("KESKI", "fin");
    persistPartialExamRegistration(examSession, RegistrationState.SUBMITTED, PartialExamType.READ);
    final Registration speakRegistration = persistPartialExamRegistration(
      examSession,
      RegistrationState.STARTED,
      PartialExamType.SPEAK
    );
    when(kehaClient.checkEligibility(eq(SSN), any(UUID.class), any(UUID.class))).thenReturn(KehaDecision.ELIGIBLE);

    final PublicIntegrationAssistanceDecisionDTO result = integrationAssistanceService.decide(speakRegistration);

    assertEquals(IntegrationAssistanceDecision.FREE, result.decision());
    assertTrue(result.otherPartialExamRegistered());
    verify(kehaClient).checkEligibility(eq(SSN), any(UUID.class), any(UUID.class));
  }

  @Test
  public void testCancelledOtherPartialExamIsNotRegistered() {
    final ExamSession examSession = persistExamSession("KESKI", "fin");
    final Registration readRegistration = persistPartialExamRegistration(
      examSession,
      RegistrationState.PAID_AND_CANCELLED,
      PartialExamType.READ
    );
    persistIntegrationAssistanceFreeRegistration(readRegistration);
    final Registration speakRegistration = persistPartialExamRegistration(
      examSession,
      RegistrationState.STARTED,
      PartialExamType.SPEAK
    );
    when(kehaClient.checkEligibility(eq(SSN), any(UUID.class), any(UUID.class))).thenReturn(KehaDecision.ELIGIBLE);

    final PublicIntegrationAssistanceDecisionDTO result = integrationAssistanceService.decide(speakRegistration);

    assertEquals(IntegrationAssistanceDecision.FREE, result.decision());
    assertFalse(result.otherPartialExamRegistered());
    verify(kehaClient).checkEligibility(eq(SSN), any(UUID.class), any(UUID.class));
  }

  @Test
  public void testRepeatedCallForSecondPartialExamReturnsOtherPartialExamRegistered() {
    final ExamSession examSession = persistExamSession("KESKI", "fin");
    persistIntegrationAssistanceFreeRegistration(
      persistPartialExamRegistration(examSession, RegistrationState.COMPLETED, PartialExamType.READ)
    );
    final Registration speakRegistration = persistPartialExamRegistration(
      examSession,
      RegistrationState.STARTED,
      PartialExamType.SPEAK
    );
    persistIntegrationAssistanceFreeRegistration(speakRegistration);

    final PublicIntegrationAssistanceDecisionDTO result = integrationAssistanceService.decide(speakRegistration);

    assertEquals(IntegrationAssistanceDecision.FREE, result.decision());
    assertTrue(result.otherPartialExamRegistered());
    verifyNoInteractions(kehaClient, auditService);
  }

  @Test
  public void testNotAllowedForAdvancedLevel() {
    assertNotAllowed(persistRegistration(persistExamSession("YLIN", "fin"), RegistrationState.STARTED));
  }

  @Test
  public void testNotAllowedForBasicLevel() {
    assertNotAllowed(persistRegistration(persistExamSession("PERUS", "fin"), RegistrationState.STARTED));
  }

  @Test
  public void testNotAllowedForEnglish() {
    assertNotAllowed(persistRegistration(persistExamSession("KESKI", "eng"), RegistrationState.STARTED));
  }

  @Test
  public void testNotAllowedForSubmittedRegistration() {
    assertNotAllowed(persistRegistration(persistExamSession("KESKI", "fin"), RegistrationState.SUBMITTED));
  }

  @Test
  public void testNotAllowedWhenRegistrationHasOtherFreeRegistrationSource() {
    final Registration registration = persistRegistration(
      persistExamSession("KESKI", "fin"),
      RegistrationState.STARTED
    );
    entityManager.persist(Factory.freeRegistration(registration));

    assertNotAllowed(registration);
  }

  @Test
  public void testDisabledIsUnavailable() {
    ReflectionTestUtils.setField(integrationAssistanceService, "enabled", false);
    final Registration registration = persistRegistration(
      persistExamSession("KESKI", "fin"),
      RegistrationState.STARTED
    );

    final PublicIntegrationAssistanceDecisionDTO result = integrationAssistanceService.decide(registration);

    assertEquals(IntegrationAssistanceDecision.UNAVAILABLE, result.decision());
    assertNull(person.getUuid());
    verifyNoInteractions(onrService, kehaClient, auditService);
  }

  private void assertAlreadyUsedByOtherExamSession(final RegistrationState state, final RegistrationKind kind) {
    final Registration other = persistRegistration(persistExamSession("KESKI", "swe"), state);
    other.setKind(kind);
    persistIntegrationAssistanceFreeRegistration(other);
    final Registration registration = persistRegistration(
      persistExamSession("KESKI", "fin"),
      RegistrationState.STARTED
    );

    final PublicIntegrationAssistanceDecisionDTO result = integrationAssistanceService.decide(registration);

    assertEquals(IntegrationAssistanceDecision.ALREADY_USED, result.decision());
    assertTrue(freeRegistrationRepository.findByRegistration(registration).isEmpty());
    verify(auditService, never()).logCreate(eq(YkiOperation.CHECK_INTEGRATION_ASSISTANCE), anyLong(), any());
    assertNull(person.getUuid());
    verifyNoInteractions(kehaClient);
  }

  private void assertSecondPartialExamIsFreeWithoutNewCheck(final RegistrationState firstState) {
    final ExamSession examSession = persistExamSession("KESKI", "fin");
    persistIntegrationAssistanceFreeRegistration(
      persistPartialExamRegistration(examSession, firstState, PartialExamType.READ)
    );
    final Registration speakRegistration = persistPartialExamRegistration(
      examSession,
      RegistrationState.STARTED,
      PartialExamType.SPEAK
    );

    final PublicIntegrationAssistanceDecisionDTO result = integrationAssistanceService.decide(speakRegistration);

    assertEquals(IntegrationAssistanceDecision.FREE, result.decision());
    assertTrue(result.otherPartialExamRegistered());
    final FreeRegistration freeRegistration = freeRegistrationRepository
      .findByRegistration(speakRegistration)
      .orElseThrow();
    assertEquals(freeRegistration.getId(), result.freeRegistrationId());
    assertEquals(FreeRegistrationSource.OTHER, freeRegistration.getSource());
    verify(auditService).logCreate(eq(YkiOperation.CREATE_FREE_REGISTRATION), eq(freeRegistration.getId()), any());
    verify(auditService, never()).logCreate(eq(YkiOperation.CHECK_INTEGRATION_ASSISTANCE), anyLong(), any());
    verifyNoInteractions(onrService, kehaClient);
  }

  private void assertOtherExamSessionDoesNotCount(final RegistrationState state, final FreeRegistrationSource source) {
    final Registration other = persistRegistration(persistExamSession("KESKI", "swe"), state);
    final FreeRegistration otherFreeRegistration = Factory.freeRegistration(other);
    otherFreeRegistration.setSource(source);
    entityManager.persist(otherFreeRegistration);
    final Registration registration = persistRegistration(
      persistExamSession("KESKI", "fin"),
      RegistrationState.STARTED
    );
    when(kehaClient.checkEligibility(eq(SSN), any(UUID.class), any(UUID.class))).thenReturn(KehaDecision.ELIGIBLE);

    assertEquals(IntegrationAssistanceDecision.FREE, integrationAssistanceService.decide(registration).decision());
  }

  @Test
  public void testStatusIsFreeForIntegrationAssistanceRegistration() {
    final Registration registration = persistRegistration(
      persistExamSession("KESKI", "fin"),
      RegistrationState.COMPLETED
    );
    persistIntegrationAssistanceFreeRegistration(registration);
    entityManager.flush();

    final IntegrationAssistanceStatusesResponseDTO response = statuses(suoritus("fin", "KT"));

    assertEquals(List.of(true), freeStatuses(response));
    assertTrue(response.virheet().isEmpty());
    final Map<String, String> target = auditedStatusTarget();
    assertEquals(person.getOid(), target.get("oid"));
    assertEquals(Long.toString(registration.getId()), target.get("registrationIds"));
  }

  @Test
  public void testStatusIsFreeForPartialExamsOfOneExamSession() {
    final ExamSession examSession = persistExamSession("KESKI", "swe");
    final Registration read = persistPartialExamRegistration(
      examSession,
      RegistrationState.COMPLETED,
      PartialExamType.READ
    );
    final Registration speak = persistPartialExamRegistration(
      examSession,
      RegistrationState.COMPLETED,
      PartialExamType.SPEAK
    );
    persistIntegrationAssistanceFreeRegistration(read);
    persistIntegrationAssistanceFreeRegistration(speak);
    entityManager.flush();

    final IntegrationAssistanceStatusesResponseDTO response = statuses(suoritus("swe", "KT"));

    assertEquals(List.of(true), freeStatuses(response));
    assertEquals(
      Set.of(Long.toString(read.getId()), Long.toString(speak.getId())),
      Set.of(auditedStatusTarget().get("registrationIds").split(","))
    );
  }

  @Test
  public void testStatusIsNotFreeWithoutIntegrationAssistance() {
    final Registration registration = persistRegistration(
      persistExamSession("KESKI", "fin"),
      RegistrationState.COMPLETED
    );
    final FreeRegistration education = Factory.freeRegistration(registration);
    entityManager.persist(education);
    entityManager.flush();

    final IntegrationAssistanceStatusesResponseDTO response = statuses(suoritus("fin", "KT"));

    assertEquals(List.of(false), freeStatuses(response));
    assertTrue(response.virheet().isEmpty());
    verifyNoInteractions(auditService);
  }

  @Test
  public void testStatusIsNotFreeForOtherLevelsAndLanguages() {
    final IntegrationAssistanceStatusesResponseDTO response = statuses(
      suoritus("fin", "YT"),
      suoritus("fin", "PT"),
      suoritus("deu", "KT")
    );

    assertEquals(List.of(false, false, false), freeStatuses(response));
    assertTrue(response.virheet().isEmpty());
    verifyNoInteractions(auditService);
  }

  @Test
  public void testStatusErrorWhenNoCompletedRegistration() {
    persistRegistration(persistExamSession("KESKI", "fin"), RegistrationState.SUBMITTED);
    entityManager.flush();

    final IntegrationAssistanceStatusesResponseDTO response = statuses(suoritus("fin", "KT"));

    assertTrue(response.tulokset().isEmpty());
    assertEquals(
      List.of(EvaluationStateError.SUORITUSTA_EI_LOYDY),
      response.virheet().stream().map(IntegrationAssistanceStatusErrorDTO::virhe).toList()
    );
  }

  @Test
  public void testStatusErrorForUnknownLevel() {
    final IntegrationAssistanceStatusesResponseDTO response = statuses(suoritus("fin", "XX"), suoritus("fin", "YT"));

    assertEquals(List.of(false), freeStatuses(response));
    assertEquals(
      List.of(EvaluationStateError.TUNTEMATON),
      response.virheet().stream().map(IntegrationAssistanceStatusErrorDTO::virhe).toList()
    );
  }

  private RegistrationIdentificationDTO suoritus(final String tutkintokieli, final String tutkintotaso) {
    return new RegistrationIdentificationDTO(
      person.getOid(),
      examDate.getExamDate(),
      tutkintokieli,
      tutkintotaso,
      List.of()
    );
  }

  private IntegrationAssistanceStatusesResponseDTO statuses(final RegistrationIdentificationDTO... suoritukset) {
    return integrationAssistanceService.getIntegrationAssistanceStatuses(
      new IntegrationAssistanceStatusesDTO(List.of(suoritukset))
    );
  }

  private static List<Boolean> freeStatuses(final IntegrationAssistanceStatusesResponseDTO response) {
    return response.tulokset().stream().map(IntegrationAssistanceStatusDTO::kotoutumistuki).toList();
  }

  @SuppressWarnings("unchecked")
  private Map<String, String> auditedStatusTarget() {
    final ArgumentCaptor<Map<String, String>> target = ArgumentCaptor.forClass(Map.class);
    verify(auditService).logIntegration(eq(YkiOperation.GET_INTEGRATION_ASSISTANCE_STATUS), target.capture());
    return target.getValue();
  }

  private void assertNotAllowed(final Registration registration) {
    final APIException exception = assertThrows(
      APIException.class,
      () -> integrationAssistanceService.decide(registration)
    );

    assertEquals(APIExceptionType.FREE_REGISTRATION_NOT_ALLOWED, exception.getExceptionType());
    assertNull(person.getUuid());
    verifyNoInteractions(onrService, kehaClient, auditService);
  }

  private IntegrationAssistanceCheckAuditDTO auditedCheck(final Registration registration) {
    final ArgumentCaptor<IntegrationAssistanceCheckAuditDTO> check = ArgumentCaptor.forClass(
      IntegrationAssistanceCheckAuditDTO.class
    );
    verify(auditService)
      .logCreate(eq(YkiOperation.CHECK_INTEGRATION_ASSISTANCE), eq(registration.getId()), check.capture());
    return check.getValue();
  }

  private ExamSession persistExamSession(final String level, final String language) {
    final ExamSession examSession = Factory.examSession(examDate);
    examSession.setLevel(level);
    examSession.setLanguage(language);
    entityManager.persist(examSession);

    return examSession;
  }

  private Registration persistRegistration(final ExamSession examSession, final RegistrationState state) {
    final Registration registration = Factory.registration(person);
    registration.setExamSession(examSession);
    registration.setState(state);
    entityManager.persist(registration);

    return registration;
  }

  private Registration persistPartialExamRegistration(
    final ExamSession examSession,
    final RegistrationState state,
    final PartialExamType partialExamType
  ) {
    final Registration registration = Factory.registration(person);
    registration.setExamSession(examSession);
    registration.setState(state);
    registration.setPartialExamType(partialExamType);
    entityManager.persist(registration);

    return registration;
  }

  private FreeRegistration persistIntegrationAssistanceFreeRegistration(final Registration registration) {
    final FreeRegistration freeRegistration = Factory.freeRegistration(registration);
    freeRegistration.setSource(FreeRegistrationSource.OTHER);
    freeRegistration.setType(FreeRegistrationType.IntegrationAssistance);
    freeRegistration.setMatriculationExam(false);
    entityManager.persist(freeRegistration);

    return freeRegistration;
  }
}
