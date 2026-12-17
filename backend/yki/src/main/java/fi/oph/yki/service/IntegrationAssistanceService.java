package fi.oph.yki.service;

import fi.oph.yki.api.dto.IntegrationAssistanceDecision;
import fi.oph.yki.api.dto.PublicIntegrationAssistanceDecisionDTO;
import fi.oph.yki.api.dto.oauth2.EvaluationStateError;
import fi.oph.yki.api.dto.oauth2.IntegrationAssistanceStatusDTO;
import fi.oph.yki.api.dto.oauth2.IntegrationAssistanceStatusErrorDTO;
import fi.oph.yki.api.dto.oauth2.IntegrationAssistanceStatusesDTO;
import fi.oph.yki.api.dto.oauth2.IntegrationAssistanceStatusesResponseDTO;
import fi.oph.yki.api.dto.oauth2.RegistrationIdentificationDTO;
import fi.oph.yki.audit.AuditService;
import fi.oph.yki.audit.YkiOperation;
import fi.oph.yki.audit.dto.IntegrationAssistanceCheckAuditDTO;
import fi.oph.yki.audit.dto.IntegrationAssistanceCheckResult;
import fi.oph.yki.model.FreeRegistration;
import fi.oph.yki.model.Person;
import fi.oph.yki.model.Registration;
import fi.oph.yki.model.type.FreeRegistrationSource;
import fi.oph.yki.model.type.LevelCode;
import fi.oph.yki.model.type.RegistrationState;
import fi.oph.yki.onr.OnrService;
import fi.oph.yki.repository.FreeRegistrationRepository;
import fi.oph.yki.repository.PersonRepository;
import fi.oph.yki.repository.RegistrationRepository;
import fi.oph.yki.service.keha.KehaClient;
import fi.oph.yki.service.keha.KehaDecision;
import fi.oph.yki.service.keha.KehaException;
import fi.oph.yki.util.exception.APIException;
import fi.oph.yki.util.exception.APIExceptionType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@RequiredArgsConstructor
@Service
public class IntegrationAssistanceService {

  private static final Logger LOG = LoggerFactory.getLogger(IntegrationAssistanceService.class);

  private static final List<RegistrationState> LIVE_REGISTRATION_STATES = List.of(
    RegistrationState.STARTED,
    RegistrationState.SUBMITTED,
    RegistrationState.COMPLETED
  );

  private final FreeRegistrationService freeRegistrationService;
  private final FreeRegistrationRepository freeRegistrationRepository;
  private final PersonRepository personRepository;
  private final RegistrationRepository registrationRepository;
  private final OnrService onrService;
  private final KehaClient kehaClient;
  private final AuditService auditService;

  @Value("${app.keha.enabled}")
  private boolean enabled;

  private static PublicIntegrationAssistanceDecisionDTO decision(final IntegrationAssistanceDecision decision) {
    return PublicIntegrationAssistanceDecisionDTO.builder().decision(decision).build();
  }

  private PublicIntegrationAssistanceDecisionDTO free(
    final Registration registration,
    final FreeRegistration freeRegistration
  ) {
    return PublicIntegrationAssistanceDecisionDTO
      .builder()
      .decision(IntegrationAssistanceDecision.FREE)
      .freeRegistrationId(freeRegistration.getId())
      .otherPartialExamRegistered(
        registrationRepository.existsByPersonOidAndExamSessionIdAndIdNotAndStateIn(
          registration.getPerson().getOid(),
          registration.getExamSession().getId(),
          registration.getId(),
          LIVE_REGISTRATION_STATES
        )
      )
      .build();
  }

  private static IntegrationAssistanceCheckAuditDTO checkResult(
    final UUID personUuid,
    final UUID correlationId,
    final IntegrationAssistanceCheckResult result
  ) {
    return IntegrationAssistanceCheckAuditDTO
      .builder()
      .personUuid(personUuid.toString())
      .correlationId(correlationId.toString())
      .result(result)
      .build();
  }

  private static IntegrationAssistanceCheckAuditDTO checkError(
    final UUID personUuid,
    final UUID correlationId,
    final String errorDetail
  ) {
    return IntegrationAssistanceCheckAuditDTO
      .builder()
      .personUuid(personUuid.toString())
      .correlationId(correlationId.toString())
      .result(IntegrationAssistanceCheckResult.ERROR)
      .errorDetail(errorDetail)
      .build();
  }

  private static String errorDetail(final String stage, final Exception e) {
    if (e instanceof InterruptedException) {
      Thread.currentThread().interrupt();
    }
    if (e instanceof KehaException) {
      return stage + ": " + e.getMessage();
    }
    return stage + ": " + e.getClass().getSimpleName();
  }

  @Transactional
  public PublicIntegrationAssistanceDecisionDTO decide(final Registration registration) {
    if (!FreeRegistrationService.isFreeRegistrationAllowed(registration, FreeRegistrationSource.OTHER)) {
      LOG.warn(
        "Integration assistance free registration not allowed. registrationId: {}, state: {}, level: {}, language: {}",
        registration.getId(),
        registration.getState(),
        registration.getExamSession().getLevel(),
        registration.getExamSession().getLanguage()
      );
      throw new APIException(APIExceptionType.FREE_REGISTRATION_NOT_ALLOWED);
    }

    if (!enabled) {
      return decision(IntegrationAssistanceDecision.UNAVAILABLE);
    }

    final String personOid = registration.getPerson().getOid();
    // Serialises concurrent decisions for the same person so that the single use can't be reserved twice.
    final Person person = personRepository.findByOidForUpdate(personOid).orElseThrow();

    final Optional<FreeRegistration> existing = freeRegistrationRepository.findByRegistration(registration);
    if (existing.isPresent()) {
      if (existing.get().getSource() == FreeRegistrationSource.OTHER) {
        return free(registration, existing.get());
      }
      LOG.warn(
        "Registration {} already has a free registration from source {}",
        registration.getId(),
        existing.get().getSource()
      );
      throw new APIException(APIExceptionType.FREE_REGISTRATION_NOT_ALLOWED);
    }

    // The check made for the other partial exam stands, so KEHA is not asked again.
    if (freeRegistrationService.isOtherPartialExamIntegrationAssistanceFree(registration)) {
      return free(registration, freeRegistrationService.createIntegrationAssistanceFreeRegistration(registration));
    }

    if (!freeRegistrationService.hasIntegrationAssistanceUseLeft(registration)) {
      return decision(IntegrationAssistanceDecision.ALREADY_USED);
    }

    final IntegrationAssistanceCheckAuditDTO check = checkEligibility(personOid, getOrCreateUuid(person));
    auditService.logCreate(YkiOperation.CHECK_INTEGRATION_ASSISTANCE, registration.getId(), check);

    return switch (check.result()) {
      case ELIGIBLE -> free(
        registration,
        freeRegistrationService.createIntegrationAssistanceFreeRegistration(registration)
      );
      case NOT_ELIGIBLE -> decision(IntegrationAssistanceDecision.NOT_ELIGIBLE);
      case ERROR -> decision(IntegrationAssistanceDecision.UNAVAILABLE);
    };
  }

  /**
   * Tells kitu, for each YKI result, whether its exam session was free because of integration
   * assistance, so that kitu can send this to KOSKI with the result. Only intermediate level
   * Finnish and Swedish can be free this way; the other results are answered without a query.
   */
  @Transactional(readOnly = true)
  public IntegrationAssistanceStatusesResponseDTO getIntegrationAssistanceStatuses(
    final IntegrationAssistanceStatusesDTO dto
  ) {
    final List<IntegrationAssistanceStatusDTO> results = new ArrayList<>();
    final List<IntegrationAssistanceStatusErrorDTO> errors = new ArrayList<>();

    for (final RegistrationIdentificationDTO suoritus : dto.suoritukset()) {
      try {
        final String level = LevelCode.fromKituLevel(suoritus.tutkintotaso()).name();
        if (
          !FreeRegistrationService.isFreeRegistrationExam(FreeRegistrationSource.OTHER, level, suoritus.tutkintokieli())
        ) {
          results.add(status(suoritus, false));
          continue;
        }

        final List<Registration> registrations = registrationRepository.findByOidAndExamDetails(
          suoritus.oppijanumero(),
          suoritus.tutkintopaiva(),
          suoritus.tutkintokieli(),
          level
        );
        if (registrations.isEmpty()) {
          errors.add(statusError(suoritus, EvaluationStateError.SUORITUSTA_EI_LOYDY));
          continue;
        }

        // Partial exams of one exam session are separate registrations that share the decision.
        final List<FreeRegistration> freeRegistrations = freeRegistrationRepository.findByRegistrationInAndSource(
          registrations,
          FreeRegistrationSource.OTHER
        );
        if (!freeRegistrations.isEmpty()) {
          auditService.logIntegration(
            YkiOperation.GET_INTEGRATION_ASSISTANCE_STATUS,
            Map.of(
              "oid",
              suoritus.oppijanumero(),
              "registrationIds",
              freeRegistrations
                .stream()
                .map(freeRegistration -> Long.toString(freeRegistration.getRegistration().getId()))
                .collect(Collectors.joining(","))
            )
          );
        }
        results.add(status(suoritus, !freeRegistrations.isEmpty()));
      } catch (final Exception e) {
        LOG.error("Error checking integration assistance status", e);
        errors.add(statusError(suoritus, EvaluationStateError.TUNTEMATON));
      }
    }

    LOG.info(
      "Integration assistance statuses checked: {}, free: {}, errors: {}",
      dto.suoritukset().size(),
      results.stream().filter(IntegrationAssistanceStatusDTO::kotoutumistuki).count(),
      errors.size()
    );

    return IntegrationAssistanceStatusesResponseDTO.builder().tulokset(results).virheet(errors).build();
  }

  private static IntegrationAssistanceStatusDTO status(
    final RegistrationIdentificationDTO suoritus,
    final boolean kotoutumistuki
  ) {
    return IntegrationAssistanceStatusDTO.builder().suoritus(suoritus).kotoutumistuki(kotoutumistuki).build();
  }

  private static IntegrationAssistanceStatusErrorDTO statusError(
    final RegistrationIdentificationDTO suoritus,
    final EvaluationStateError error
  ) {
    return IntegrationAssistanceStatusErrorDTO.builder().suoritus(suoritus).virhe(error).build();
  }

  private UUID getOrCreateUuid(final Person person) {
    if (person.getUuid() == null) {
      person.setUuid(UUID.randomUUID());
      personRepository.saveAndFlush(person);
    }
    return person.getUuid();
  }

  private IntegrationAssistanceCheckAuditDTO checkEligibility(final String personOid, final UUID personUuid) {
    // One per check, sent to KEHA so that the check can be found in their logs too.
    final UUID correlationId = UUID.randomUUID();
    final String ssn;
    try {
      ssn = onrService.getPersonalData(personOid).getIdentityNumber();
    } catch (final Exception e) {
      LOG.error("ONR lookup failed for integration assistance check, personUuid: {}", personUuid, e);
      return checkError(personUuid, correlationId, errorDetail("ONR", e));
    }

    if (ssn == null || ssn.isBlank()) {
      LOG.error("No identity number in ONR for integration assistance check, personUuid: {}", personUuid);
      return checkError(personUuid, correlationId, "ONR: identity number missing");
    }

    try {
      return checkResult(
        personUuid,
        correlationId,
        kehaClient.checkEligibility(ssn, personUuid, correlationId) == KehaDecision.ELIGIBLE
          ? IntegrationAssistanceCheckResult.ELIGIBLE
          : IntegrationAssistanceCheckResult.NOT_ELIGIBLE
      );
    } catch (final Exception e) {
      LOG.error("KEHA eligibility check failed, personUuid: {}, correlationId: {}", personUuid, correlationId, e);
      return checkError(personUuid, correlationId, errorDetail("KEHA", e));
    }
  }
}
