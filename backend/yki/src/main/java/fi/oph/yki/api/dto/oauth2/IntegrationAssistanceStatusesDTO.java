package fi.oph.yki.api.dto.oauth2;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import lombok.NonNull;

public record IntegrationAssistanceStatusesDTO(
  @NonNull @NotNull List<@Valid RegistrationIdentificationDTO> suoritukset
) {}
