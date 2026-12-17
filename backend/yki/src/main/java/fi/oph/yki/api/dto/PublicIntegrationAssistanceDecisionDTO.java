package fi.oph.yki.api.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.NonNull;

@Builder
public record PublicIntegrationAssistanceDecisionDTO(
  @NonNull @NotNull IntegrationAssistanceDecision decision,
  Long freeRegistrationId,
  // True when the person has another live registration to the same exam session, i.e. the other partial exam.
  boolean otherPartialExamRegistered
) {}
