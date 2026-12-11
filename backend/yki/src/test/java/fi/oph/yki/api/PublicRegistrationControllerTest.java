package fi.oph.yki.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import fi.oph.yki.api.dto.PublicEducationUpdateDTO;
import fi.oph.yki.api.dto.PublicFreeRegistrationDTO;
import fi.oph.yki.api.dto.PublicRegistrationDetailsDTO;
import fi.oph.yki.config.ControllerExceptionAdvice;
import fi.oph.yki.model.Identity;
import fi.oph.yki.model.Person;
import fi.oph.yki.model.Registration;
import fi.oph.yki.model.type.AppLocale;
import fi.oph.yki.service.PaymentService;
import fi.oph.yki.service.PublicIdentityService;
import fi.oph.yki.service.PublicRegistrationService;
import fi.oph.yki.service.RegistrationService;
import fi.oph.yki.service.koski.KoskiService;
import fi.oph.yki.util.exception.APIException;
import fi.oph.yki.util.exception.APIExceptionType;
import jakarta.annotation.Resource;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(PublicRegistrationController.class)
@Import(ControllerExceptionAdvice.class)
@WithMockUser
@TestPropertySource(properties = "app.v2.enabled=true")
class PublicRegistrationControllerTest {

  private static final String PAYMENT_REDIRECT_URL = "/v2/api/examSession/1/registration/2/payment/redirect";
  private static final String LOGIN_LINK_URL = "/v2/api/examSession/1/registration/2/login-link";
  private static final String EDUCATION_URL = "/v2/api/examSession/1/registration/2/education";
  private static final String PERSON_OID = "1.2.246.562.24.00000000001";
  private static final String PAYTRAIL_URL = "https://pay.paytrail.com/pay/test";
  private static final String SUCCESS_URL = "https://foo.bar/yki/ilmoittautuminen/v2/maksu/tila?status=payment-success";
  private static final String ERROR_URL = "https://foo.bar/yki/ilmoittautuminen/v2/maksu/tila?status=payment-error";

  @Resource
  private MockMvc mockMvc;

  @MockitoBean
  private PaymentService paymentService;

  @MockitoBean
  private PublicIdentityService publicIdentityService;

  @MockitoBean
  private PublicRegistrationService publicRegistrationService;

  @MockitoBean
  private RegistrationService registrationService;

  @MockitoBean
  private KoskiService koskiService;

  private final Identity identity = new Identity();

  @BeforeEach
  public void setUp() {
    final Person person = new Person();
    person.setOid(PERSON_OID);
    identity.setPerson(person);

    when(publicIdentityService.getIdentityFromSession(any())).thenReturn(identity);
    when(paymentService.getPaymentSuccessRedirectUrl(1L)).thenReturn(SUCCESS_URL);
    when(paymentService.getPaymentErrorRedirectUrl(1L)).thenReturn(ERROR_URL);
  }

  @Test
  public void testRedirectToPaymentRedirectsToPaytrail() throws Exception {
    when(paymentService.createPaymentForRegistration(2L, identity, AppLocale.SV)).thenReturn(PAYTRAIL_URL);

    mockMvc
      .perform(get(PAYMENT_REDIRECT_URL).param("lang", "sv"))
      .andExpect(status().is3xxRedirection())
      .andExpect(redirectedUrl(PAYTRAIL_URL));
  }

  @Test
  public void testRedirectToPaymentForPaidRegistrationRedirectsToSuccessPage() throws Exception {
    when(paymentService.createPaymentForRegistration(eq(2L), any(), any()))
      .thenThrow(new APIException(APIExceptionType.REGISTRATION_ALREADY_PAID));

    mockMvc
      .perform(get(PAYMENT_REDIRECT_URL))
      .andExpect(status().is3xxRedirection())
      .andExpect(redirectedUrl(SUCCESS_URL));
  }

  @Test
  public void testRedirectToPaymentFailureRedirectsToErrorPage() throws Exception {
    when(paymentService.createPaymentForRegistration(eq(2L), any(), any()))
      .thenThrow(new APIException(APIExceptionType.REGISTRATION_NOT_OWNED));

    mockMvc
      .perform(get(PAYMENT_REDIRECT_URL))
      .andExpect(status().is3xxRedirection())
      .andExpect(redirectedUrl(ERROR_URL));
  }

  @Test
  public void testRedirectToPaymentWithoutIdentityRedirectsToErrorPage() throws Exception {
    when(publicIdentityService.getIdentityFromSession(any()))
      .thenThrow(new APIException(APIExceptionType.NO_IDENTITY_SESSION));

    mockMvc
      .perform(get(PAYMENT_REDIRECT_URL))
      .andExpect(status().is3xxRedirection())
      .andExpect(redirectedUrl(ERROR_URL));
  }

  @Test
  public void testGetRegistrationDetailsHasExpiresIn() throws Exception {
    when(publicRegistrationService.getRegistrationDetails(identity, 2L))
      .thenReturn(PublicRegistrationDetailsDTO.builder().id(2L).expiresIn(1800L).build());

    mockMvc
      .perform(get("/v2/api/examSession/1/registration/2"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.registration_id").value(2))
      .andExpect(jsonPath("$.expires_in").value(1800));
  }

  @Test
  public void testCreateLoginLink() throws Exception {
    mockMvc
      .perform(
        post(LOGIN_LINK_URL)
          .with(csrf())
          .param("lang", "sv")
          .contentType(MediaType.APPLICATION_JSON)
          .content("{\"email\": \" testi@example.com \"}")
      )
      .andExpect(status().isOk());

    verify(publicRegistrationService).createLoginLink(identity, 1L, 2L, "testi@example.com", "sv");
  }

  @Test
  public void testCreateLoginLinkWithInvalidEmailIsBadRequest() throws Exception {
    mockMvc
      .perform(
        post(LOGIN_LINK_URL)
          .with(csrf())
          .param("lang", "fi")
          .contentType(MediaType.APPLICATION_JSON)
          .content("{\"email\": \"ei-sahkoposti\"}")
      )
      .andExpect(status().isBadRequest());

    verifyNoInteractions(publicRegistrationService);
  }

  @Test
  public void testCreateLoginLinkForOtherIdentityIsBadRequest() throws Exception {
    doThrow(new APIException(APIExceptionType.REGISTRATION_NOT_OWNED))
      .when(publicRegistrationService)
      .createLoginLink(identity, 1L, 2L, "testi@example.com", "fi");

    mockMvc
      .perform(
        post(LOGIN_LINK_URL)
          .with(csrf())
          .param("lang", "fi")
          .contentType(MediaType.APPLICATION_JSON)
          .content("{\"email\": \"testi@example.com\"}")
      )
      .andExpect(status().isBadRequest())
      .andExpect(jsonPath("$.errorCode").value("registrationNotOwned"));
  }

  @Test
  public void testCancelRegistration() throws Exception {
    mockMvc.perform(delete("/v2/api/examSession/1/registration/2").with(csrf())).andExpect(status().isOk());

    verify(publicRegistrationService).cancelRegistration(identity, 1L, 2L);
  }

  @Test
  public void testCancelRegistrationNotStartedIsBadRequest() throws Exception {
    doThrow(new APIException(APIExceptionType.REGISTRATION_NOT_STARTED))
      .when(publicRegistrationService)
      .cancelRegistration(identity, 1L, 2L);

    mockMvc
      .perform(delete("/v2/api/examSession/1/registration/2").with(csrf()))
      .andExpect(status().isBadRequest())
      .andExpect(jsonPath("$.errorCode").value("registrationNotStarted"));
  }

  @Test
  public void testGetEducationsUsesPersonOidFromIdentity() throws Exception {
    final Registration registration = new Registration();
    when(koskiService.getEducations(PERSON_OID)).thenReturn(List.of());
    when(registrationService.findRegistration(2L, PERSON_OID)).thenReturn(registration);
    when(registrationService.getUsedFreeRegistrations(registration)).thenReturn(2L);

    mockMvc
      .perform(get(EDUCATION_URL))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.usedFreeRegistrations").value(2));
  }

  @Test
  public void testGetEducationsWithoutPersonIsBadRequest() throws Exception {
    identity.setPerson(null);

    mockMvc.perform(get(EDUCATION_URL)).andExpect(status().isBadRequest());

    verifyNoInteractions(koskiService, registrationService);
  }

  @Test
  public void testUpdateEducationUsesPersonOidFromIdentity() throws Exception {
    final Registration registration = new Registration();
    final PublicEducationUpdateDTO educationUpdateDTO = PublicEducationUpdateDTO.builder().build();
    when(registrationService.findRegistration(2L, PERSON_OID)).thenReturn(registration);
    when(registrationService.hasFreeRegistrationsLeft(registration)).thenReturn(true);
    when(registrationService.updateFreeRegistration(registration, educationUpdateDTO))
      .thenReturn(PublicFreeRegistrationDTO.builder().id(3L).build());

    mockMvc
      .perform(post(EDUCATION_URL).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
      .andExpect(status().isCreated())
      .andExpect(jsonPath("$.id").value(3));
  }

  @Test
  public void testUpdateEducationWithoutFreeRegistrationsLeftIsBadRequest() throws Exception {
    final Registration registration = new Registration();
    when(registrationService.findRegistration(2L, PERSON_OID)).thenReturn(registration);
    when(registrationService.hasFreeRegistrationsLeft(registration)).thenReturn(false);

    mockMvc
      .perform(post(EDUCATION_URL).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
      .andExpect(status().isBadRequest());

    verify(registrationService, never()).updateFreeRegistration(any(), any());
  }
}
