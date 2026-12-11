package fi.oph.yki.api.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import fi.oph.yki.model.type.IdentityAuthMethod;
import lombok.Builder;
import lombok.NonNull;

@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record PublicSessionUserDTO(
  @NonNull IdentityAuthMethod authMethod,
  String firstName,
  String lastName,
  String email
) {}
