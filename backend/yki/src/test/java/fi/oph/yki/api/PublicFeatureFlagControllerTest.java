package fi.oph.yki.api;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import fi.oph.yki.config.ControllerExceptionAdvice;
import fi.oph.yki.model.type.FeatureFlag;
import fi.oph.yki.service.FeatureFlagService;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * No `app.v2.enabled=true` here: the controller must exist also when V2 is off.
 */
@WebMvcTest(PublicFeatureFlagController.class)
@Import(ControllerExceptionAdvice.class)
@WithMockUser
class PublicFeatureFlagControllerTest {

  private static final String BASE_URL = "/v2/api/public/featureFlags";

  @Resource
  private MockMvc mockMvc;

  @MockitoBean
  private FeatureFlagService featureFlagService;

  @Test
  public void testFeatureFlagsWhenV2IsEnabled() throws Exception {
    when(featureFlagService.isEnabled(FeatureFlag.V2)).thenReturn(true);

    mockMvc.perform(get(BASE_URL)).andExpect(status().isOk()).andExpect(jsonPath("$.v2").value(true));
  }

  @Test
  public void testFeatureFlagsWhenV2IsDisabled() throws Exception {
    when(featureFlagService.isEnabled(FeatureFlag.V2)).thenReturn(false);

    mockMvc.perform(get(BASE_URL)).andExpect(status().isOk()).andExpect(jsonPath("$.v2").value(false));
  }
}
