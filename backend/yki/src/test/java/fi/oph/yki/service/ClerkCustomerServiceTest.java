package fi.oph.yki.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

import fi.oph.yki.Factory;
import fi.oph.yki.PostgresTestcontainerConfig;
import fi.oph.yki.api.dto.clerk.ClerkCustomerSearchRequestDTO;
import fi.oph.yki.api.dto.clerk.ClerkCustomerSummaryDTO;
import fi.oph.yki.audit.AuditService;
import fi.oph.yki.audit.LoggerImpl;
import fi.oph.yki.config.Constants;
import fi.oph.yki.model.ExamDate;
import fi.oph.yki.model.ExamSession;
import fi.oph.yki.model.Organizer;
import fi.oph.yki.model.Participant;
import fi.oph.yki.model.Person;
import fi.oph.yki.model.Registration;
import fi.oph.yki.onr.OnrService;
import fi.oph.yki.onr.dto.PersonalDataDTO;
import fi.oph.yki.repository.OrganizerRepository;
import fi.oph.yki.repository.PersonRepository;
import fi.oph.yki.repository.RegistrationRepository;
import fi.vm.sade.auditlog.ApplicationType;
import fi.vm.sade.auditlog.Audit;
import jakarta.annotation.Resource;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;

@WithMockUser
@DataJpaTest
@ActiveProfiles("test-postgres")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestcontainerConfig.class)
class ClerkCustomerServiceTest {

  // The OID of Factory.person().
  private static final String PERSON_OID = "1.2.3.4.5";
  private static final String INDIVIDUALISED_PERSON_OID = "1.2.3.4.6";
  // ONR has not been asked yet.
  private static final String NO_STATUS_PERSON_OID = "1.2.3.4.7";
  private static final String NO_REGISTRATION_PERSON_OID = "1.2.3.4.8";
  private static final String HENKILO_UI_URL = "https://virkailija.example.fi/henkilo-ui";

  @Resource
  private PersonRepository personRepository;

  @Resource
  private OrganizerRepository organizerRepository;

  @Resource
  private RegistrationRepository registrationRepository;

  @MockitoBean
  private OnrService onrService;

  @Resource
  private TestEntityManager entityManager;

  private ClerkCustomerService clerkCustomerService;

  private Organizer organizer;

  private ExamSession examSession;

  private Participant participant;

  @BeforeEach
  public void setup() throws Exception {
    final AuditService auditService = new AuditService(
      new Audit(new LoggerImpl(), Constants.SERVICENAME, ApplicationType.VIRKAILIJA)
    );
    clerkCustomerService =
      new ClerkCustomerService(personRepository, organizerRepository, registrationRepository, onrService, auditService);
    ReflectionTestUtils.setField(clerkCustomerService, "henkiloUiUrl", HENKILO_UI_URL);
    ReflectionTestUtils.setField(clerkCustomerService, "v2Enabled", true);
    when(onrService.getPersonalData(PERSON_OID)).thenReturn(new PersonalDataDTO());

    // A person whom ONR has not individualised, with one registration to the organiser's session.
    organizer = Factory.organizer();
    final ExamDate examDate = Factory.examDate();
    examSession = Factory.examSession(examDate);
    examSession.setOrganizer(organizer);
    final Person person = Factory.person();
    person.setIndividualised(false);
    person.setOnrLastSyncAt(LocalDateTime.now());
    participant = Factory.participant("test@example.com");
    final Registration registration = Factory.registration(person);
    registration.setParticipant(participant);
    registration.setExamSession(examSession);

    entityManager.persist(organizer);
    entityManager.persist(examDate);
    entityManager.persist(examSession);
    entityManager.persist(person);
    entityManager.persist(participant);
    entityManager.persist(registration);
    entityManager.flush();
    entityManager.clear();
  }

  private static boolean isNotIndividualised(final Page<ClerkCustomerSummaryDTO> customers, final String oid) {
    return customers
      .getContent()
      .stream()
      .filter(customer -> customer.person().oid().equals(oid))
      .findFirst()
      .orElseThrow()
      .person()
      .notIndividualised();
  }

  @Test
  public void testClerkSeesNotIndividualisedPerson() throws Exception {
    final var customers = clerkCustomerService.searchClerkCustomers(
      PageRequest.of(0, 10),
      ClerkCustomerSearchRequestDTO.builder().build()
    );

    assertTrue(customers.getContent().get(0).person().notIndividualised());
    assertTrue(clerkCustomerService.getClerkCustomerDetails(PERSON_OID).person().notIndividualised());
  }

  @Test
  public void testOrganiserSeesNotIndividualisedPerson() throws Exception {
    final var customers = clerkCustomerService.searchOrganizerCustomers(
      PageRequest.of(0, 10),
      ClerkCustomerSearchRequestDTO.builder().build(),
      organizer.getOid()
    );

    assertTrue(customers.getContent().get(0).person().notIndividualised());
    assertTrue(clerkCustomerService.getCustomerDetails(PERSON_OID, organizer.getOid()).person().notIndividualised());
  }

  @Test
  public void testOnlyPersonsWithRegistrationWithoutIndividualisationAreNotIndividualised() throws Exception {
    persistPerson(INDIVIDUALISED_PERSON_OID, true, true);
    persistPerson(NO_STATUS_PERSON_OID, null, true);
    persistPerson(NO_REGISTRATION_PERSON_OID, false, false);

    final var customers = clerkCustomerService.searchClerkCustomers(
      PageRequest.of(0, 10),
      ClerkCustomerSearchRequestDTO.builder().build()
    );

    assertTrue(isNotIndividualised(customers, PERSON_OID));
    assertFalse(isNotIndividualised(customers, INDIVIDUALISED_PERSON_OID));
    assertTrue(isNotIndividualised(customers, NO_STATUS_PERSON_OID));
    assertFalse(isNotIndividualised(customers, NO_REGISTRATION_PERSON_OID));
  }

  @Test
  public void testClerkGetsOnrUrl() throws Exception {
    final String onrUrl = HENKILO_UI_URL + "/oppija/" + PERSON_OID + "?permissionCheckService=YKI";
    final var customers = clerkCustomerService.searchClerkCustomers(
      PageRequest.of(0, 10),
      ClerkCustomerSearchRequestDTO.builder().build()
    );

    assertEquals(onrUrl, customers.getContent().get(0).person().onrUrl());
    assertEquals(onrUrl, clerkCustomerService.getClerkCustomerDetails(PERSON_OID).person().onrUrl());
  }

  @Test
  public void testOrganiserGetsNoOnrUrl() throws Exception {
    final var customers = clerkCustomerService.searchOrganizerCustomers(
      PageRequest.of(0, 10),
      ClerkCustomerSearchRequestDTO.builder().build(),
      organizer.getOid()
    );

    assertNull(customers.getContent().get(0).person().onrUrl());
    assertNull(clerkCustomerService.getCustomerDetails(PERSON_OID, organizer.getOid()).person().onrUrl());
  }

  @Test
  public void testClerkFilterReturnsOnlyNotIndividualisedPersons() throws Exception {
    persistPerson(INDIVIDUALISED_PERSON_OID, true, true);

    final var customers = clerkCustomerService.searchClerkCustomers(
      PageRequest.of(0, 10),
      ClerkCustomerSearchRequestDTO.builder().onlyNotIndividualised(true).build()
    );

    assertEquals(
      List.of(PERSON_OID),
      customers.getContent().stream().map(customer -> customer.person().oid()).toList()
    );
  }

  @Test
  public void testOrganiserSearchIgnoresNotIndividualisedFilter() throws Exception {
    persistPerson(INDIVIDUALISED_PERSON_OID, true, true);

    final var customers = clerkCustomerService.searchOrganizerCustomers(
      PageRequest.of(0, 10),
      ClerkCustomerSearchRequestDTO.builder().onlyNotIndividualised(true).build(),
      organizer.getOid()
    );

    assertEquals(
      Set.of(PERSON_OID, INDIVIDUALISED_PERSON_OID),
      customers.getContent().stream().map(customer -> customer.person().oid()).collect(Collectors.toSet())
    );
  }

  @Test
  public void testV2DisabledUsesSsnAndIgnoresNotIndividualisedFilter() throws Exception {
    ReflectionTestUtils.setField(clerkCustomerService, "v2Enabled", false);
    // Not individualised, but has an SSN.
    final PersonalDataDTO withSsn = new PersonalDataDTO();
    withSsn.setOidHenkilo(PERSON_OID);
    withSsn.setIdentityNumber("010170-960F");
    when(onrService.getPersonalData(PERSON_OID)).thenReturn(withSsn);
    when(onrService.listPersonDetails(anyList())).thenReturn(List.of(withSsn));
    // Individualised, but has no SSN.
    persistPerson(INDIVIDUALISED_PERSON_OID, true, true);
    when(onrService.getPersonalData(INDIVIDUALISED_PERSON_OID)).thenReturn(new PersonalDataDTO());

    final var customers = clerkCustomerService.searchClerkCustomers(
      PageRequest.of(0, 10),
      ClerkCustomerSearchRequestDTO.builder().onlyNotIndividualised(true).build()
    );

    assertEquals(2, customers.getTotalElements());
    assertFalse(isNotIndividualised(customers, PERSON_OID));
    assertTrue(isNotIndividualised(customers, INDIVIDUALISED_PERSON_OID));
    assertFalse(clerkCustomerService.getClerkCustomerDetails(PERSON_OID).person().notIndividualised());
    assertTrue(clerkCustomerService.getClerkCustomerDetails(INDIVIDUALISED_PERSON_OID).person().notIndividualised());
  }

  private void persistPerson(final String oid, final Boolean individualised, final boolean hasRegistration) {
    final Person person = Factory.person();
    person.setOid(oid);
    person.setIndividualised(individualised);
    person.setOnrLastSyncAt(individualised == null ? null : LocalDateTime.now());
    entityManager.persist(person);

    if (hasRegistration) {
      final Registration registration = Factory.registration(person);
      // setup() cleared the entity manager, so load the participant and the session again.
      registration.setParticipant(entityManager.find(Participant.class, participant.getId()));
      registration.setExamSession(entityManager.find(ExamSession.class, examSession.getId()));
      entityManager.persist(registration);
    }

    entityManager.flush();
    entityManager.clear();
  }
}
