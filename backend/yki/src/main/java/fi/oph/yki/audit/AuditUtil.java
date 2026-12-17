package fi.oph.yki.audit;

import fi.oph.yki.util.StringUtil;
import fi.vm.sade.auditlog.User;
import fi.vm.sade.javautils.http.HttpServletRequestUtils;
import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Optional;
import org.ietf.jgss.GSSException;
import org.ietf.jgss.Oid;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

public class AuditUtil {

  public static User getUser() {
    final RequestAttributes requestAttributes = RequestContextHolder.getRequestAttributes();

    if (requestAttributes instanceof ServletRequestAttributes) {
      HttpServletRequest request = ((ServletRequestAttributes) requestAttributes).getRequest();
      return getUser(request);
    }
    return getUserOnlyWithIp();
  }

  private static User getUser(final HttpServletRequest request) {
    final InetAddress inetAddress = getInetAddress(request);
    final String session = request.getSession().getId();
    final String userAgent = request.getHeader("User-Agent");

    return getOptionalOid(request)
      .map(oid -> new User(oid, inetAddress, session, userAgent))
      .orElseGet(() -> new User(inetAddress, session, userAgent));
  }

  private static InetAddress getInetAddress(final HttpServletRequest request) {
    final String remoteAddress = HttpServletRequestUtils.getRemoteAddress(
      request.getHeader("X-Real-IP"),
      request.getHeader("X-Forwarded-For"),
      request.getRemoteAddr(),
      request.getRequestURI()
    );
    try {
      return InetAddress.getByName(remoteAddress);
    } catch (UnknownHostException e) {
      throw new RuntimeException(e);
    }
  }

  private static Optional<Oid> getOptionalOid(final HttpServletRequest request) {
    final String reqOid = StringUtil.getOidFromRequest(request);

    if (reqOid != null) {
      return toOid(reqOid);
    }

    return getOptionalClerkOid();
  }

  private static Optional<Oid> toOid(final String oidString) {
    return Optional
      .ofNullable(oidString)
      .map(oid -> {
        try {
          return new Oid(oid);
        } catch (GSSException e) {
          throw new RuntimeException(e);
        }
      });
  }

  public static User getClerkUser() {
    final RequestAttributes requestAttributes = RequestContextHolder.getRequestAttributes();

    if (requestAttributes instanceof ServletRequestAttributes) {
      HttpServletRequest request = ((ServletRequestAttributes) requestAttributes).getRequest();
      final InetAddress inetAddress = getInetAddress(request);
      final String session = request.getSession().getId();
      final String userAgent = request.getHeader("User-Agent");
      return getOptionalClerkOid()
        .map(oid -> new User(oid, inetAddress, session, userAgent))
        .orElseGet(() -> new User(inetAddress, session, userAgent));
    }
    return getUserOnlyWithIp();
  }

  private static Optional<Oid> getOptionalClerkOid() {
    return Optional
      .ofNullable(SecurityContextHolder.getContext().getAuthentication())
      .filter(Authentication::isAuthenticated)
      .flatMap(authentication -> toOid(authentication.getName()));
  }

  public static User getPublicUser() {
    final RequestAttributes requestAttributes = RequestContextHolder.getRequestAttributes();

    if (requestAttributes instanceof ServletRequestAttributes) {
      HttpServletRequest request = ((ServletRequestAttributes) requestAttributes).getRequest();
      final InetAddress inetAddress = getInetAddress(request);
      final String session = request.getSession().getId();
      final String userAgent = request.getHeader("User-Agent");
      return getOptionalPublicOid()
        .map(oid -> new User(oid, inetAddress, session, userAgent))
        .orElseGet(() -> new User(inetAddress, session, userAgent));
    }
    return getUserOnlyWithIp();
  }

  private static Optional<Oid> getOptionalPublicOid() {
    return Optional
      .ofNullable(SecurityContextHolder.getContext().getAuthentication())
      .filter(authentication -> !(authentication instanceof AnonymousAuthenticationToken))
      .filter(Authentication::isAuthenticated)
      .flatMap(authentication -> Optional.ofNullable(authentication.getName()))
      .map(oid -> {
        try {
          return new Oid(oid);
        } catch (GSSException e) {
          throw new RuntimeException(e);
        }
      });
  }

  /**
   * An integration authenticated with OAuth2. Its name is an OID only when the client is a
   * service user, so the user is recorded without an OID otherwise. Integration requests are
   * stateless, so no session is created.
   */
  public static User getIntegrationUser() {
    final RequestAttributes requestAttributes = RequestContextHolder.getRequestAttributes();

    if (requestAttributes instanceof ServletRequestAttributes servletRequestAttributes) {
      final HttpServletRequest request = servletRequestAttributes.getRequest();
      final InetAddress inetAddress = getInetAddress(request);
      final String userAgent = request.getHeader("User-Agent");
      return getIntegrationName()
        .flatMap(AuditUtil::toOptionalOid)
        .map(oid -> new User(oid, inetAddress, null, userAgent))
        .orElseGet(() -> new User(inetAddress, null, userAgent));
    }
    return getUserOnlyWithIp();
  }

  public static Optional<String> getIntegrationName() {
    return Optional
      .ofNullable(SecurityContextHolder.getContext().getAuthentication())
      .filter(Authentication::isAuthenticated)
      .map(Authentication::getName);
  }

  private static Optional<Oid> toOptionalOid(final String oid) {
    try {
      return Optional.of(new Oid(oid));
    } catch (GSSException e) {
      return Optional.empty();
    }
  }

  public static User getUserOnlyWithIp() {
    return new User(getIp(), null, null);
  }

  private static InetAddress getIp() {
    try {
      return InetAddress.getLocalHost();
    } catch (UnknownHostException e) {
      return InetAddress.getLoopbackAddress();
    }
  }
}
