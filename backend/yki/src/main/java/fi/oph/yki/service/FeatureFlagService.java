package fi.oph.yki.service;

import fi.oph.yki.model.type.FeatureFlag;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class FeatureFlagService {

  private final Environment environment;

  /**
   * Reads `app.<key>.enabled`, the same property that `@ConditionalOnProperty` uses on the V2 controllers.
   */
  public boolean isEnabled(final FeatureFlag featureFlag) {
    return Boolean.parseBoolean(environment.getProperty("app." + featureFlag.getPropertyKey() + ".enabled"));
  }
}
