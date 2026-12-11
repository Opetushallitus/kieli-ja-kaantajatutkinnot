package fi.oph.yki.api;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

import fi.oph.yki.model.type.FeatureFlag;
import fi.oph.yki.service.FeatureFlagService;
import jakarta.annotation.Resource;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Not behind `app.v2.enabled`: the frontend must get the flags also when V2 is off.
 */
@RestController
@RequestMapping(value = "/v2/api/public/featureFlags", produces = APPLICATION_JSON_VALUE)
public class PublicFeatureFlagController {

  @Resource
  private FeatureFlagService featureFlagService;

  @GetMapping
  public Map<String, Boolean> getFeatureFlags() {
    return Arrays
      .stream(FeatureFlag.values())
      .collect(Collectors.toMap(FeatureFlag::getPropertyKey, featureFlagService::isEnabled));
  }
}
