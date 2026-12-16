package fi.oph.yki.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fi.oph.yki.Factory;
import fi.oph.yki.PostgresTestcontainerConfig;
import fi.oph.yki.api.dto.PublicOpenRegistrationDTO;
import fi.oph.yki.api.dto.PublicSessionUserDTO;
import fi.oph.yki.model.ExamDate;
import fi.oph.yki.model.ExamSession;
import fi.oph.yki.model.Identity;
import fi.oph.yki.model.Person;
import fi.oph.yki.model.Registration;
import fi.oph.yki.model.type.IdentityAuthMethod;
import fi.oph.yki.model.type.RegistrationState;
import fi.oph.yki.repository.IdentityRepository;
import fi.oph.yki.repository.RegistrationRepository;
import jakarta.annotation.Resource;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;

@DataJpaTest
@ActiveProfiles("test-postgres")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestcontainerConfig.class)
class PublicSessionServiceTest {

  private static final String FRONTEND_BASE_URL = "https://foo.bar/yki";
  private static final String LOGOUT_SUCCESS_URL = FRONTEND_BASE_URL + "/uloskirjautuminen-onnistui";
  private static final String CAS_OPPIJA_LOGOUT_URL = "https://cas.foo.bar/cas-oppija/logout";

  @Resource
  private IdentityRepository identityRepository;

  @Resource
  private RegistrationRepository registrationRepository;

  @Resource
  private TestEntityManager entityManager;

  private PublicIdentityService publicIdentityService;

  private PublicSessionService publicSessionService;

  @BeforeEach
  public void setup() {
    final MockEnvironment environment = new MockEnvironment()
      .withProperty("app.base-url.public-frontend", FRONTEND_BASE_URL)
      .withProperty("cas.oppija.logout-url", CAS_OPPIJA_LOGOUT_URL);

    publicIdentityService = new PublicIdentityService(identityRepository);
    publicSessionService = new PublicSessionService(publicIdentityService, registrationRepository, environment);
  }

  @Test
  public void testNoUserWithoutSession() {
    assertNull(publicSessionService.getSession(null).user());
    assertTrue(publicSessionService.getOpenRegistrations(null).openRegistrations().isEmpty());
  }

  @Test
  public void testNoUserWithoutIdentityInSession() {
    assertNull(publicSessionService.getSession(new MockHttpSession()).user());
  }

  @Test
  public void testNoUserBeforeIdentification() {
    final MockHttpSession session = createSession(persistIdentity(IdentityAuthMethod.SESSION, null));

    assertNull(publicSessionService.getSession(session).user());
  }

  @Test
  public void testSuomiFiUserHasName() {
    final Person person = entityManager.persist(Factory.person());
    final MockHttpSession session = createSession(persistIdentity(IdentityAuthMethod.SUOMI_FI, person));

    final PublicSessionUserDTO user = publicSessionService.getSession(session).user();

    assertEquals(IdentityAuthMethod.SUOMI_FI, user.authMethod());
    assertEquals("Testi", user.firstName());
    assertEquals("Henkilö", user.lastName());
    assertNull(user.email());
  }

  @Test
  public void testEmailUserHasEmailOfLogin() {
    final MockHttpSession session = createSession(persistIdentity(IdentityAuthMethod.EMAIL, null));
    publicIdentityService.setEmailToSession(session, "testi@foo.bar");

    final PublicSessionUserDTO user = publicSessionService.getSession(session).user();

    assertEquals(IdentityAuthMethod.EMAIL, user.authMethod());
    assertEquals("testi@foo.bar", user.email());
    assertNull(user.firstName());
  }

  @Test
  public void testEmailUserHasEmailOfPersonWithoutEmailOfLogin() {
    final Person person = Factory.person();
    person.setEmail("henkilo@foo.bar");
    entityManager.persist(person);
    final MockHttpSession session = createSession(persistIdentity(IdentityAuthMethod.EMAIL, person));

    assertEquals("henkilo@foo.bar", publicSessionService.getSession(session).user().email());
  }

  @Test
  public void testNoUserAfterPaymentLinkLogin() {
    final Identity identity = persistIdentity(IdentityAuthMethod.EMAIL, null);
    persistRegistration(identity, RegistrationState.STARTED, LocalDateTime.now().plusMinutes(10));
    final MockHttpSession session = createSession(identity);
    publicIdentityService.setPaymentLinkLoginToSession(session);

    assertNull(publicSessionService.getSession(session).user());
    assertTrue(publicSessionService.getOpenRegistrations(session).openRegistrations().isEmpty());
  }

  @Test
  public void testNewLoginReplacesPaymentLinkLogin() {
    final Identity identity = persistIdentity(IdentityAuthMethod.EMAIL, null);
    final MockHttpSession session = createSession(identity);
    publicIdentityService.setPaymentLinkLoginToSession(session);

    publicIdentityService.setIdentityToSession(session, identity);
    publicIdentityService.setEmailToSession(session, "testi@foo.bar");

    assertEquals("testi@foo.bar", publicSessionService.getSession(session).user().email());
  }

  @Test
  public void testOpenRegistrationsAreTheIdentitysStartedOnes() {
    final LocalDateTime now = LocalDateTime.now();
    final Identity identity = persistIdentity(IdentityAuthMethod.SUOMI_FI, null);
    final Identity otherIdentity = persistIdentity(IdentityAuthMethod.SUOMI_FI, null);
    final Registration expiresLater = persistRegistration(identity, RegistrationState.STARTED, now.plusMinutes(20));
    final Registration expiresFirst = persistRegistration(identity, RegistrationState.STARTED, now.plusMinutes(5));
    persistRegistration(identity, RegistrationState.STARTED, now.minusMinutes(1));
    persistRegistration(identity, RegistrationState.SUBMITTED, now.plusDays(7));
    persistRegistration(otherIdentity, RegistrationState.STARTED, now.plusMinutes(10));
    entityManager.flush();
    entityManager.clear();

    final List<PublicOpenRegistrationDTO> openRegistrations = publicSessionService
      .getOpenRegistrations(createSession(identity))
      .openRegistrations();

    assertEquals(
      List.of(expiresFirst.getId(), expiresLater.getId()),
      openRegistrations.stream().map(PublicOpenRegistrationDTO::registrationId).toList()
    );
    assertEquals(expiresFirst.getExamSession().getId(), openRegistrations.get(0).examSessionId());
  }

  @Test
  public void testNoOpenRegistrationsBeforeIdentification() {
    final Identity identity = persistIdentity(IdentityAuthMethod.SESSION, null);
    persistRegistration(identity, RegistrationState.STARTED, LocalDateTime.now().plusMinutes(10));

    assertTrue(publicSessionService.getOpenRegistrations(createSession(identity)).openRegistrations().isEmpty());
  }

  @Test
  public void testLogoutRedirectWithoutSession() {
    assertEquals(LOGOUT_SUCCESS_URL, publicSessionService.getLogoutRedirectUrl(null));
  }

  @Test
  public void testLogoutRedirectAfterEmailLogin() {
    final MockHttpSession session = createSession(persistIdentity(IdentityAuthMethod.EMAIL, null));

    assertEquals(LOGOUT_SUCCESS_URL, publicSessionService.getLogoutRedirectUrl(session));
  }

  @Test
  public void testLogoutRedirectAfterSuomiFiLoginGoesThroughCasOppija() {
    final MockHttpSession session = createSession(persistIdentity(IdentityAuthMethod.SUOMI_FI, null));

    assertEquals(
      CAS_OPPIJA_LOGOUT_URL + "?service=https%3A%2F%2Ffoo.bar%2Fyki%2Fuloskirjautuminen-onnistui",
      publicSessionService.getLogoutRedirectUrl(session)
    );
  }

  private Identity persistIdentity(final IdentityAuthMethod authMethod, final Person person) {
    final Identity identity = Factory.identity();
    identity.setAuthMethod(authMethod);
    identity.setPerson(person);

    return entityManager.persist(identity);
  }

  private Registration persistRegistration(
    final Identity identity,
    final RegistrationState state,
    final LocalDateTime expiresAt
  ) {
    final ExamDate examDate = entityManager.persist(Factory.examDate());
    final ExamSession examSession = entityManager.persist(Factory.examSession(examDate));
    final Person person = Factory.person();
    person.setOid("1.2.3.4." + identity.getId() + "." + examSession.getId());
    entityManager.persist(person);
    final Registration registration = Factory.registration(person);
    registration.setExamSession(examSession);
    registration.setIdentity(identity);
    registration.setState(state);
    registration.setExpiresAt(expiresAt);

    return entityManager.persist(registration);
  }

  private MockHttpSession createSession(final Identity identity) {
    final MockHttpSession session = new MockHttpSession();
    publicIdentityService.setIdentityToSession(session, identity);

    return session;
  }
}
