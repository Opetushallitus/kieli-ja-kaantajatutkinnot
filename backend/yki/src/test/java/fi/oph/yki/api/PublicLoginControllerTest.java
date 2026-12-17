package fi.oph.yki.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import fi.oph.yki.config.ControllerExceptionAdvice;
import fi.oph.yki.model.ExamSession;
import fi.oph.yki.model.Identity;
import fi.oph.yki.model.PaymentLink;
import fi.oph.yki.model.Person;
import fi.oph.yki.model.Registration;
import fi.oph.yki.model.RegistrationLoginLink;
import fi.oph.yki.model.type.IdentityAuthMethod;
import fi.oph.yki.model.type.RegistrationKind;
import fi.oph.yki.onr.OnrService;
import fi.oph.yki.repository.IdentityRepository;
import fi.oph.yki.service.PaymentService;
import fi.oph.yki.service.PersonService;
import fi.oph.yki.service.PublicAuthService;
import fi.oph.yki.service.PublicIdentityService;
import fi.oph.yki.service.PublicRegistrationService;
import fi.oph.yki.service.RegistrationLoginLinkService;
import fi.oph.yki.util.exception.APIException;
import fi.oph.yki.util.exception.APIExceptionType;
import jakarta.annotation.Resource;
import java.util.Map;
import java.util.Optional;
import org.apereo.cas.client.authentication.AttributePrincipalImpl;
import org.apereo.cas.client.validation.AssertionImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.cas.authentication.CasAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@WebMvcTest(PublicLoginController.class)
@Import({ ControllerExceptionAdvice.class, PublicIdentityService.class })
@WithMockUser
@TestPropertySource(properties = "app.v2.enabled=true")
class PublicLoginControllerTest {

  private static final String ERROR_URL = "https://foo.bar/yki/ilmoittautuminen/v2/maksu/tila?status=payment-error";
  private static final String SUOMI_FI_SUCCESS_URL = "/v2/login/registration/1/2/success";

  @Resource
  private MockMvc mockMvc;

  @MockitoBean
  private PaymentService paymentService;

  @MockitoBean
  private PublicAuthService publicAuthService;

  @MockitoBean
  private PublicRegistrationService publicRegistrationService;

  @MockitoBean
  private PersonService personService;

  @MockitoBean
  private IdentityRepository identityRepository;

  @MockitoBean
  private RegistrationLoginLinkService registrationLoginLinkService;

  @MockitoBean
  private OnrService onrService;

  @BeforeEach
  public void setUp() {
    final Identity identity = new Identity();
    identity.setId(3L);
    final ExamSession examSession = new ExamSession();
    examSession.setId(1L);
    final Registration registration = new Registration();
    registration.setId(2L);
    registration.setExamSession(examSession);
    final PaymentLink paymentLink = new PaymentLink();
    paymentLink.setIdentity(identity);
    paymentLink.setRegistration(registration);

    when(paymentService.getActivePaymentLink("code")).thenReturn(paymentLink);
    when(paymentService.getPaymentErrorRedirectUrl(null)).thenReturn(ERROR_URL);
  }

  @Test
  public void testLoginWithPaymentLinkStartsSessionAndRedirectsToPayment() throws Exception {
    final MvcResult result = mockMvc
      .perform(get("/v2/login/payment").param("code", "code").param("lang", "sv"))
      .andExpect(status().is3xxRedirection())
      .andExpect(
        redirectedUrl("http://localhost:8083/yki/v2/api/examSession/1/registration/2/payment/redirect?lang=sv")
      )
      .andReturn();

    assertEquals(3L, result.getRequest().getSession().getAttribute("identityId"));
    assertEquals(Boolean.TRUE, result.getRequest().getSession().getAttribute("isPaymentLinkLogin"));
  }

  @Test
  public void testLoginWithPaymentLinkWithoutLang() throws Exception {
    mockMvc
      .perform(get("/v2/login/payment").param("code", "code"))
      .andExpect(status().is3xxRedirection())
      .andExpect(redirectedUrl("http://localhost:8083/yki/v2/api/examSession/1/registration/2/payment/redirect"));
  }

  @Test
  public void testLoginWithExpiredPaymentLinkRedirectsToErrorPage() throws Exception {
    when(paymentService.getActivePaymentLink("expired"))
      .thenThrow(new APIException(APIExceptionType.PAYMENT_LINK_EXPIRED));
    final MockHttpSession session = new MockHttpSession();

    mockMvc
      .perform(get("/v2/login/payment").param("code", "expired").session(session))
      .andExpect(status().is3xxRedirection())
      .andExpect(redirectedUrl(ERROR_URL));

    assertNull(session.getAttribute("identityId"));
  }

  @Test
  public void testLoginWithRegistrationLinkStartsSessionAndRedirectsToRegistrationForm() throws Exception {
    final RegistrationLoginLink loginLink = registrationLoginLink(RegistrationKind.ADMISSION);
    when(registrationLoginLinkService.getActiveLoginLink("login-code")).thenReturn(loginLink);

    final MvcResult result = mockMvc
      .perform(get("/v2/login/registration").param("code", "login-code"))
      .andExpect(status().is3xxRedirection())
      .andExpect(redirectedUrl("http://localhost:4003/yki/ilmoittautuminen/v2/tutkintotilaisuus/1/2"))
      .andReturn();

    assertEquals(3L, result.getRequest().getSession().getAttribute("identityId"));
    assertEquals("testi@foo.bar", result.getRequest().getSession().getAttribute("identityEmail"));
    assertNull(result.getRequest().getSession().getAttribute("isPaymentLinkLogin"));
    assertEquals(IdentityAuthMethod.EMAIL, loginLink.getIdentity().getAuthMethod());
    verify(identityRepository).save(loginLink.getIdentity());
  }

  @Test
  public void testLoginWithQueueRegistrationLinkRedirectsToQueueForm() throws Exception {
    when(registrationLoginLinkService.getActiveLoginLink("login-code"))
      .thenReturn(registrationLoginLink(RegistrationKind.QUEUE));

    mockMvc
      .perform(get("/v2/login/registration").param("code", "login-code"))
      .andExpect(status().is3xxRedirection())
      .andExpect(redirectedUrl("http://localhost:4003/yki/ilmoittautuminen/v2/tutkintotilaisuus/1/2/jono"));
  }

  @Test
  public void testLoginWithExpiredRegistrationLinkRedirectsToRegistrationFrontPage() throws Exception {
    when(registrationLoginLinkService.getActiveLoginLink("expired"))
      .thenThrow(new APIException(APIExceptionType.LOGIN_LINK_EXPIRED));
    final MockHttpSession session = new MockHttpSession();

    mockMvc
      .perform(get("/v2/login/registration").param("code", "expired").session(session))
      .andExpect(status().is3xxRedirection())
      .andExpect(redirectedUrl("http://localhost:4003/yki/ilmoittautuminen/v2"));

    assertNull(session.getAttribute("identityId"));
  }

  @Test
  public void testSuomiFiLoginWithPersonOidDoesNotCallOnr() throws Exception {
    final Identity identity = identityInRepository();
    final Person person = new Person();
    when(personService.createOrUpdatePerson(any())).thenReturn(person);

    mockMvc
      .perform(
        get(SUOMI_FI_SUCCESS_URL)
          .session(identitySession())
          .with(
            authentication(casToken(Map.of("personOid", "1.2.246.562.24.1", "firstName", "Testi", "sn", "Henkilö")))
          )
      )
      .andExpect(status().is3xxRedirection());

    verify(personService).createOrUpdatePerson(argThat(dto -> "1.2.246.562.24.1".equals(dto.personOid())));
    verify(publicRegistrationService).updateRegistrationPerson(2L, identity, person);
    verifyNoInteractions(onrService);
  }

  @Test
  public void testSuomiFiLoginReplacesEarlierLoginDetailsInSession() throws Exception {
    identityInRepository();
    when(personService.createOrUpdatePerson(any())).thenReturn(new Person());
    final MockHttpSession session = identitySession();
    session.setAttribute("isPaymentLinkLogin", Boolean.TRUE);
    session.setAttribute("identityEmail", "testi@foo.bar");

    mockMvc
      .perform(
        get(SUOMI_FI_SUCCESS_URL)
          .session(session)
          .with(
            authentication(casToken(Map.of("personOid", "1.2.246.562.24.1", "firstName", "Testi", "sn", "Henkilö")))
          )
      )
      .andExpect(status().is3xxRedirection());

    assertEquals(3L, session.getAttribute("identityId"));
    assertNull(session.getAttribute("isPaymentLinkLogin"));
    assertNull(session.getAttribute("identityEmail"));
  }

  @Test
  public void testSuomiFiLoginWithoutPersonOidFindsOrCreatesOnrPerson() throws Exception {
    final Identity identity = identityInRepository();
    final Person person = new Person();
    when(personService.createOrUpdatePerson(any())).thenReturn(person);
    when(onrService.findOrCreatePersonByIdentityNumber("Testi Matti", "Henkilö", "010190-123A"))
      .thenReturn(Optional.of("1.2.246.562.24.2"));

    mockMvc
      .perform(
        get(SUOMI_FI_SUCCESS_URL)
          .session(identitySession())
          .with(authentication(casToken(suomiFiAttributesWithoutOid())))
      )
      .andExpect(status().is3xxRedirection());

    verify(personService)
      .createOrUpdatePerson(
        argThat(dto -> "1.2.246.562.24.2".equals(dto.personOid()) && "010190-123A".equals(dto.personIdentifier()))
      );
    verify(publicRegistrationService).updateRegistrationPerson(2L, identity, person);
  }

  @Test
  public void testSuomiFiLoginWithoutOnrPersonLeavesRegistrationWithoutPerson() throws Exception {
    when(onrService.findOrCreatePersonByIdentityNumber(any(), any(), any())).thenReturn(Optional.empty());

    mockMvc
      .perform(
        get(SUOMI_FI_SUCCESS_URL)
          .session(identitySession())
          .with(authentication(casToken(suomiFiAttributesWithoutOid())))
      )
      .andExpect(status().is3xxRedirection());

    verifyNoInteractions(personService, publicRegistrationService);
  }

  @Test
  public void testSuomiFiLoginWithOnrErrorLeavesRegistrationWithoutPerson() throws Exception {
    when(onrService.findOrCreatePersonByIdentityNumber(any(), any(), any())).thenThrow(new RuntimeException("ONR"));

    mockMvc
      .perform(
        get(SUOMI_FI_SUCCESS_URL)
          .session(identitySession())
          .with(authentication(casToken(suomiFiAttributesWithoutOid())))
      )
      .andExpect(status().is3xxRedirection());

    verifyNoInteractions(personService, publicRegistrationService);
  }

  private Identity identityInRepository() {
    final Identity identity = new Identity();
    identity.setId(3L);
    when(identityRepository.findById(Long.valueOf(3L))).thenReturn(Optional.of(identity));

    return identity;
  }

  private static MockHttpSession identitySession() {
    final MockHttpSession session = new MockHttpSession();
    session.setAttribute("identityId", 3L);

    return session;
  }

  private static Map<String, Object> suomiFiAttributesWithoutOid() {
    return Map.of("firstName", "Testi Matti", "sn", "Henkilö", "personIdentifier", "010190-123A");
  }

  private static CasAuthenticationToken casToken(final Map<String, Object> attributes) {
    final AssertionImpl assertion = new AssertionImpl(new AttributePrincipalImpl("suomi-fi-user", attributes));

    return new CasAuthenticationToken(
      "key",
      "suomi-fi-user",
      "ticket",
      AuthorityUtils.createAuthorityList("ROLE_USER"),
      new User("suomi-fi-user", "", AuthorityUtils.createAuthorityList("ROLE_USER")),
      assertion
    );
  }

  private static RegistrationLoginLink registrationLoginLink(final RegistrationKind kind) {
    final Identity identity = new Identity();
    identity.setId(3L);
    final ExamSession examSession = new ExamSession();
    examSession.setId(1L);
    final Registration registration = new Registration();
    registration.setId(2L);
    registration.setExamSession(examSession);
    registration.setKind(kind);
    final RegistrationLoginLink loginLink = new RegistrationLoginLink();
    loginLink.setIdentity(identity);
    loginLink.setRegistration(registration);
    loginLink.setEmail("testi@foo.bar");

    return loginLink;
  }
}
