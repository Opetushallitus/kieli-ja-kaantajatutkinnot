package fi.oph.yki.api;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import fi.oph.yki.api.dto.PublicOpenRegistrationDTO;
import fi.oph.yki.api.dto.PublicOpenRegistrationsDTO;
import fi.oph.yki.api.dto.PublicSessionDTO;
import fi.oph.yki.api.dto.PublicSessionUserDTO;
import fi.oph.yki.config.ControllerExceptionAdvice;
import fi.oph.yki.model.type.IdentityAuthMethod;
import fi.oph.yki.service.PublicSessionService;
import jakarta.annotation.Resource;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(PublicSessionController.class)
@Import(ControllerExceptionAdvice.class)
@TestPropertySource(properties = "app.v2.enabled=true")
@WithMockUser
class PublicSessionControllerTest {

  private static final String BASE_URL = "/v2/api/public/session";

  @Resource
  private MockMvc mockMvc;

  @MockitoBean
  private PublicSessionService publicSessionService;

  @Test
  public void testSessionWithUser() throws Exception {
    when(publicSessionService.getSession(any()))
      .thenReturn(
        PublicSessionDTO
          .builder()
          .user(
            PublicSessionUserDTO
              .builder()
              .authMethod(IdentityAuthMethod.SUOMI_FI)
              .firstName("Testi")
              .lastName("Henkilö")
              .build()
          )
          .build()
      );

    mockMvc
      .perform(get(BASE_URL))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.user.auth_method").value("SUOMI_FI"))
      .andExpect(jsonPath("$.user.first_name").value("Testi"))
      .andExpect(jsonPath("$.user.last_name").value("Henkilö"));
  }

  @Test
  public void testSessionWithoutUser() throws Exception {
    when(publicSessionService.getSession(any())).thenReturn(PublicSessionDTO.builder().build());

    mockMvc.perform(get(BASE_URL)).andExpect(status().isOk()).andExpect(jsonPath("$.user").doesNotExist());
  }

  @Test
  public void testOpenRegistrations() throws Exception {
    when(publicSessionService.getOpenRegistrations(any()))
      .thenReturn(
        PublicOpenRegistrationsDTO
          .builder()
          .openRegistrations(
            List.of(
              PublicOpenRegistrationDTO
                .builder()
                .registrationId(2L)
                .examSessionId(1L)
                .expiresAt(LocalDateTime.of(2026, 12, 9, 12, 30))
                .build()
            )
          )
          .build()
      );

    mockMvc
      .perform(get(BASE_URL + "/open-registrations"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.open_registrations[0].registration_id").value(2))
      .andExpect(jsonPath("$.open_registrations[0].exam_session_id").value(1))
      .andExpect(jsonPath("$.open_registrations[0].expires_at").value("2026-12-09T12:30:00"));
  }

  @Test
  public void testLogoutInvalidatesSessionAndRedirects() throws Exception {
    final MockHttpSession session = new MockHttpSession();
    when(publicSessionService.getLogoutRedirectUrl(session))
      .thenReturn("https://foo.bar/yki/uloskirjautuminen-onnistui");

    mockMvc
      .perform(get(BASE_URL + "/logout").session(session))
      .andExpect(status().is3xxRedirection())
      .andExpect(redirectedUrl("https://foo.bar/yki/uloskirjautuminen-onnistui"));

    assertTrue(session.isInvalid());
  }

  @Test
  public void testLogoutIgnoresRedirectParameter() throws Exception {
    when(publicSessionService.getLogoutRedirectUrl(any())).thenReturn("https://foo.bar/yki/uloskirjautuminen-onnistui");

    mockMvc
      .perform(get(BASE_URL + "/logout").param("redirect", "https://evil.example"))
      .andExpect(redirectedUrl("https://foo.bar/yki/uloskirjautuminen-onnistui"));
  }
}
