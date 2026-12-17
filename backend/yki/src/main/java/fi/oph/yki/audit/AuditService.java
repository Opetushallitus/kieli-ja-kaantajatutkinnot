package fi.oph.yki.audit;

import fi.vm.sade.auditlog.Audit;
import fi.vm.sade.auditlog.Changes;
import fi.vm.sade.auditlog.Target;
import fi.vm.sade.auditlog.User;
import jakarta.annotation.Resource;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@RequiredArgsConstructor
@Service
public class AuditService {

  private static final Logger LOG = LoggerFactory.getLogger(AuditService.class);

  @Resource
  private final Audit audit;

  @Value("${dev.web.security.off:false}")
  private Boolean devWebSecurityOff;

  public void logOperation(final YkiOperation operation) {
    log(operation, new Target.Builder().build(), Changes.EMPTY);
  }

  public void logById(final YkiOperation operation, final long id) {
    log(operation, new Target.Builder().setField("id", Long.toString(id)).build(), Changes.EMPTY);
  }

  public void logById(final YkiOperation operation, final String id) {
    log(operation, new Target.Builder().setField("id", id).build(), Changes.EMPTY);
  }

  public <T> void logUpdate(final YkiOperation operation, final long id, final T dtoBefore, final T dtoAfter) {
    log(
      operation,
      new Target.Builder().setField("id", Long.toString(id)).build(),
      Changes.updatedDto(dtoAfter, dtoBefore)
    );
  }

  public <T> void logCreate(final YkiOperation operation, final long id, final T dto) {
    log(operation, new Target.Builder().setField("id", Long.toString(id)).build(), Changes.addedDto(dto));
  }

  public void logClerkWithTarget(final YkiOperation operation, final Target target) {
    logClerk(operation, target, Changes.EMPTY);
  }

  public void logClerkById(final YkiOperation operation, final String id) {
    logClerk(operation, new Target.Builder().setField("id", id).build(), Changes.EMPTY);
  }

  private void logClerk(final YkiOperation operation, final Target target, final Changes changes) {
    final User user = getClerkUser();
    audit.log(user, operation, target, changes);
  }

  private User getClerkUser() {
    if (devWebSecurityOff != null && devWebSecurityOff) {
      LOG.warn("dev.web.security.off is OFF, auditing only IP");
      return AuditUtil.getUserOnlyWithIp();
    }
    return AuditUtil.getClerkUser();
  }

  public void logPublicById(final YkiOperation operation, final String id) {
    logPublic(operation, new Target.Builder().setField("id", id).build(), Changes.EMPTY);
  }

  private void logPublic(final YkiOperation operation, final Target target, final Changes changes) {
    final User user = AuditUtil.getPublicUser();
    audit.log(user, operation, target, changes);
  }

  public void logIntegration(final YkiOperation operation, final Map<String, String> targetFields) {
    final Target.Builder target = new Target.Builder();
    targetFields.forEach(target::setField);
    AuditUtil.getIntegrationName().ifPresent(name -> target.setField("client", name));
    audit.log(AuditUtil.getIntegrationUser(), operation, target.build(), Changes.EMPTY);
  }

  private void log(final YkiOperation operation, final Target target, final Changes changes) {
    final User user = getUser();
    audit.log(user, operation, target, changes);
  }

  private User getUser() {
    if (devWebSecurityOff != null && devWebSecurityOff) {
      // AuditUtil expects username to be Oid, anonymousUser does not work.
      LOG.warn("dev.web.security.off is OFF, auditing only IP");
      return AuditUtil.getUserOnlyWithIp();
    }
    return AuditUtil.getUser();
  }
}
