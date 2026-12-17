package fi.oph.yki.api.dto.oauth2;

import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.NonNull;

/**
 * Whether the exam session of a result was free because the person receives integration
 * assistance (kotoutumistuki).
 */
@Builder
public record IntegrationAssistanceStatusDTO(
  @NonNull @NotNull RegistrationIdentificationDTO suoritus,
  boolean kotoutumistuki
) {}
