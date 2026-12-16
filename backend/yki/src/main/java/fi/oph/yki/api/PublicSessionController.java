package fi.oph.yki.api;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

import fi.oph.yki.api.dto.PublicOpenRegistrationsDTO;
import fi.oph.yki.api.dto.PublicSessionDTO;
import fi.oph.yki.service.PublicSessionService;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(value = "/v2/api/public/session", produces = APPLICATION_JSON_VALUE)
@ConditionalOnProperty(name = "app.v2.enabled", havingValue = "true")
public class PublicSessionController {

  @Resource
  private PublicSessionService publicSessionService;

  @GetMapping
  public PublicSessionDTO getSession(final HttpServletRequest request) {
    return publicSessionService.getSession(request.getSession(false));
  }

  @GetMapping(path = "/open-registrations")
  public PublicOpenRegistrationsDTO getOpenRegistrations(final HttpServletRequest request) {
    return publicSessionService.getOpenRegistrations(request.getSession(false));
  }

  /**
   * The redirect is not taken from the request, so that the endpoint cannot be used as an open redirect.
   */
  @GetMapping(path = "/logout")
  public void logout(final HttpServletRequest request, final HttpServletResponse response) throws IOException {
    final HttpSession session = request.getSession(false);
    final String redirectUrl = publicSessionService.getLogoutRedirectUrl(session);

    if (session != null) {
      session.invalidate();
    }
    SecurityContextHolder.clearContext();

    response.sendRedirect(redirectUrl);
  }
}
