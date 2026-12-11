package fi.oph.yki.api.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.time.LocalDateTime;
import lombok.Builder;
import lombok.NonNull;

@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record PublicOpenRegistrationDTO(
  @NonNull Long registrationId,
  @NonNull Long examSessionId,
  @NonNull LocalDateTime expiresAt
) {}
