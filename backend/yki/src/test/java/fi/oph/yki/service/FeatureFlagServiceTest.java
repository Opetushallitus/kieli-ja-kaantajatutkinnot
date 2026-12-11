package fi.oph.yki.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fi.oph.yki.model.type.FeatureFlag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class FeatureFlagServiceTest {

  @Test
  public void testIsEnabledWhenPropertyIsTrue() {
    final FeatureFlagService service = new FeatureFlagService(
      new MockEnvironment().withProperty("app.v2.enabled", "true")
    );

    assertTrue(service.isEnabled(FeatureFlag.V2));
  }

  @Test
  public void testIsDisabledWhenPropertyIsFalse() {
    final FeatureFlagService service = new FeatureFlagService(
      new MockEnvironment().withProperty("app.v2.enabled", "false")
    );

    assertFalse(service.isEnabled(FeatureFlag.V2));
  }

  @Test
  public void testIsDisabledWhenPropertyIsMissing() {
    final FeatureFlagService service = new FeatureFlagService(new MockEnvironment());

    assertFalse(service.isEnabled(FeatureFlag.V2));
  }
}
