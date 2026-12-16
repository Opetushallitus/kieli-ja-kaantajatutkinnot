package fi.oph.yki.service;

import fi.oph.yki.api.dto.PublicOpenRegistrationDTO;
import fi.oph.yki.api.dto.PublicOpenRegistrationsDTO;
import fi.oph.yki.api.dto.PublicSessionDTO;
import fi.oph.yki.api.dto.PublicSessionUserDTO;
import fi.oph.yki.model.Identity;
import fi.oph.yki.model.Person;
import fi.oph.yki.model.type.IdentityAuthMethod;
import fi.oph.yki.model.type.RegistrationState;
import fi.oph.yki.repository.RegistrationRepository;
import jakarta.servlet.http.HttpSession;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The logged-in user of the public side, for the session header of the V2 flow.
 */
@RequiredArgsConstructor
@Service
public class PublicSessionService {

  private static final Set<IdentityAuthMethod> LOGGED_IN_AUTH_METHODS = Set.of(
    IdentityAuthMethod.EMAIL,
    IdentityAuthMethod.SUOMI_FI
  );

  private final PublicIdentityService publicIdentityService;
  private final RegistrationRepository registrationRepository;
  private final Environment environment;

  @Transactional(readOnly = true)
  public PublicSessionDTO getSession(final HttpSession session) {
    final PublicSessionUserDTO user = findLoggedInIdentity(session)
      .map(identity -> createUserDTO(session, identity))
      .orElse(null);

    return PublicSessionDTO.builder().user(user).build();
  }

  /**
   * Only the registrations of the session's own identity: the registration pages accept no other.
   */
  @Transactional(readOnly = true)
  public PublicOpenRegistrationsDTO getOpenRegistrations(final HttpSession session) {
    final List<PublicOpenRegistrationDTO> openRegistrations = findLoggedInIdentity(session)
      .map(identity ->
        registrationRepository
          .findOpenRegistrationsByIdentityId(identity.getId(), RegistrationState.STARTED, LocalDateTime.now())
          .stream()
          .map(r ->
            PublicOpenRegistrationDTO
              .builder()
              .registrationId(r.getId())
              .examSessionId(r.getExamSessionId())
              .expiresAt(r.getExpiresAt())
              .build()
          )
          .toList()
      )
      .orElse(List.of());

    return PublicOpenRegistrationsDTO.builder().openRegistrations(openRegistrations).build();
  }

  /**
   * After a Suomi.fi login, the user is also logged out from CAS oppija, which then returns to the logout page.
   */
  @Transactional(readOnly = true)
  public String getLogoutRedirectUrl(final HttpSession session) {
    final String logoutSuccessUrl =
      environment.getRequiredProperty("app.base-url.public-frontend") + "/uloskirjautuminen-onnistui";

    final boolean isSuomiFiLogin = findLoggedInIdentity(session)
      .map(identity -> identity.getAuthMethod() == IdentityAuthMethod.SUOMI_FI)
      .orElse(false);

    if (!isSuomiFiLogin) {
      return logoutSuccessUrl;
    }

    return (
      environment.getRequiredProperty("cas.oppija.logout-url") +
      "?service=" +
      URLEncoder.encode(logoutSuccessUrl, StandardCharsets.UTF_8)
    );
  }

  private Optional<Identity> findLoggedInIdentity(final HttpSession session) {
    if (session == null || publicIdentityService.isPaymentLinkLogin(session)) {
      return Optional.empty();
    }

    return publicIdentityService
      .findIdentityFromSession(session)
      .filter(identity -> LOGGED_IN_AUTH_METHODS.contains(identity.getAuthMethod()));
  }

  private PublicSessionUserDTO createUserDTO(final HttpSession session, final Identity identity) {
    final Person person = identity.getPerson();

    if (identity.getAuthMethod() == IdentityAuthMethod.SUOMI_FI) {
      return PublicSessionUserDTO
        .builder()
        .authMethod(identity.getAuthMethod())
        .firstName(person != null ? person.getFirstName() : null)
        .lastName(person != null ? person.getLastName() : null)
        .build();
    }

    final String email = publicIdentityService
      .getEmailFromSession(session)
      .orElse(person != null ? person.getEmail() : null);

    return PublicSessionUserDTO.builder().authMethod(identity.getAuthMethod()).email(email).build();
  }
}
