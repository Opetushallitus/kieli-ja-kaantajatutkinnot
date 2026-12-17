package fi.oph.yki.config.security;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import fi.oph.yki.PostgresTestcontainerConfig;
import fi.oph.yki.api.dto.oauth2.IntegrationAssistanceStatusesResponseDTO;
import fi.oph.yki.config.Constants;
import fi.oph.yki.service.IntegrationAssistanceService;
import jakarta.annotation.Resource;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test-postgres")
@Import(PostgresTestcontainerConfig.class)
class OAuth2RegistrationSecurityTest {

  private static final String INTEGRATION_ASSISTANCE_URL = "/v2/api/oauth2/registration/integration-assistance";

  @Resource
  private MockMvc mockMvc;

  @MockitoBean
  private IntegrationAssistanceService integrationAssistanceService;

  @BeforeEach
  public void setUp() {
    when(integrationAssistanceService.getIntegrationAssistanceStatuses(any()))
      .thenReturn(IntegrationAssistanceStatusesResponseDTO.builder().tulokset(List.of()).virheet(List.of()).build());
  }

  // Spring does not check CSRF for requests with a bearer token. The jwt() post processor sets
  // the authentication without the header, so the test requests carry a CSRF token instead.
  private static MockHttpServletRequestBuilder integrationAssistanceRequest() {
    return post(INTEGRATION_ASSISTANCE_URL)
      .with(csrf())
      .contentType(MediaType.APPLICATION_JSON)
      .content("{\"suoritukset\": []}");
  }

  @Test
  public void testIntegrationAssistanceStatusesWithEvaluationUpdaterRole() throws Exception {
    mockMvc
      .perform(
        integrationAssistanceRequest()
          .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_" + Constants.APP_EVALUATION_UPDATER_ROLE)))
      )
      .andExpect(status().isOk());

    verify(integrationAssistanceService).getIntegrationAssistanceStatuses(any());
  }

  @Test
  public void testIntegrationAssistanceStatusesWithoutRole() throws Exception {
    mockMvc
      .perform(
        integrationAssistanceRequest()
          .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_" + Constants.APP_ADMIN_ROLE)))
      )
      .andExpect(status().isForbidden());

    verify(integrationAssistanceService, never()).getIntegrationAssistanceStatuses(any());
  }

  @Test
  public void testIntegrationAssistanceStatusesWithoutAuthentication() throws Exception {
    mockMvc.perform(integrationAssistanceRequest()).andExpect(status().isUnauthorized());

    verify(integrationAssistanceService, never()).getIntegrationAssistanceStatuses(any());
  }
}
