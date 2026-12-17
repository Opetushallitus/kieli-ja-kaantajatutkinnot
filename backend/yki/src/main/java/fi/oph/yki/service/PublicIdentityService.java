package fi.oph.yki.service;

import fi.oph.yki.model.Identity;
import fi.oph.yki.model.Person;
import fi.oph.yki.model.type.IdentityAuthMethod;
import fi.oph.yki.repository.IdentityRepository;
import fi.oph.yki.service.dto.PersonDTO;
import fi.oph.yki.util.exception.APIException;
import fi.oph.yki.util.exception.APIExceptionType;
import jakarta.servlet.http.HttpSession;
import java.time.LocalDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@RequiredArgsConstructor
@Service
public class PublicIdentityService {

  private static final String IDENTITY_ID_SESSION_KEY = "identityId";
  private static final String EMAIL_SESSION_KEY = "identityEmail";
  private static final String PAYMENT_LINK_LOGIN_SESSION_KEY = "isPaymentLinkLogin";

  private final IdentityRepository identityRepository;

  @Transactional(readOnly = true)
  public Identity getIdentity(final long identityId) {
    return identityRepository.findById(identityId).orElse(null);
  }

  @Transactional(readOnly = true)
  public Identity getIdentityFromSession(final HttpSession session) {
    final Long existingIdentityId = (Long) session.getAttribute(IDENTITY_ID_SESSION_KEY);

    if (existingIdentityId == null) {
      throw new APIException(APIExceptionType.NO_IDENTITY_SESSION);
    }

    final Identity existing = identityRepository.findById(existingIdentityId).orElse(null);
    if (existing != null) {
      return existing;
    } else {
      throw new APIException(APIExceptionType.NO_IDENTITY_SESSION);
    }
  }

  @Transactional(readOnly = true)
  public Optional<Identity> findIdentityFromSession(final HttpSession session) {
    final Long identityId = (Long) session.getAttribute(IDENTITY_ID_SESSION_KEY);

    return identityId != null ? identityRepository.findById(identityId) : Optional.empty();
  }

  @Transactional
  public Identity getOrCreateIdentityFromSession(final HttpSession session) {
    final Long existingIdentityId = (Long) session.getAttribute(IDENTITY_ID_SESSION_KEY);

    if (existingIdentityId != null) {
      final Identity existing = identityRepository.findById(existingIdentityId).orElse(null);
      if (existing != null) {
        return existing;
      }
    }

    final Identity identity = createIdentity();
    session.setAttribute(IDENTITY_ID_SESSION_KEY, identity.getId());

    return identity;
  }

  /**
   * A new login replaces the details of an earlier login in the same session.
   */
  public void setIdentityToSession(final HttpSession session, final Identity identity) {
    session.setAttribute(IDENTITY_ID_SESSION_KEY, identity.getId());
    session.removeAttribute(EMAIL_SESSION_KEY);
    session.removeAttribute(PAYMENT_LINK_LOGIN_SESSION_KEY);
  }

  /**
   * The email of an email login. The identity has no email of its own, and the person may not exist yet.
   */
  public void setEmailToSession(final HttpSession session, final String email) {
    session.setAttribute(EMAIL_SESSION_KEY, email);
  }

  public Optional<String> getEmailFromSession(final HttpSession session) {
    return Optional.ofNullable((String) session.getAttribute(EMAIL_SESSION_KEY));
  }

  /**
   * A payment link gives access to the payment only. As in legacy, the user is not shown as logged in.
   */
  public void setPaymentLinkLoginToSession(final HttpSession session) {
    session.setAttribute(PAYMENT_LINK_LOGIN_SESSION_KEY, Boolean.TRUE);
  }

  public boolean isPaymentLinkLogin(final HttpSession session) {
    return Boolean.TRUE.equals(session.getAttribute(PAYMENT_LINK_LOGIN_SESSION_KEY));
  }

  @Transactional
  public Identity createIdentity() {
    final Identity identity = new Identity();
    identity.setAuthMethod(IdentityAuthMethod.SESSION);
    identity.setCreatedAt(LocalDateTime.now());
    identity.setModifiedAt(LocalDateTime.now());

    return identityRepository.saveAndFlush(identity);
  }

  @Transactional
  public void updateAuthMethod(final Identity identity, final IdentityAuthMethod authMethod) {
    identity.setAuthMethod(authMethod);
    identity.setModifiedAt(LocalDateTime.now());
    identityRepository.save(identity);
  }

  public void updatePerson(Identity identity, Person person) {}
}
