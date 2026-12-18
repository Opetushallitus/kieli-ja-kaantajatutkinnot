package fi.oph.yki.scheduled;

import fi.oph.yki.repository.RegistrationRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Expires registrations into EXPIRED_NOT_SUBMITTED, EXPIRED_NOT_PAID
 * and EXPIRED_QUEUE depending on the registration kind and state.
 *
 * Touches only v2 registrations, Clojure backend keeps expiring v1
 * registrations into EXPIRED.
 */
@Component
@ConditionalOnProperty(name = RegistrationStateScheduledTask.ENABLED_PROPERTY, havingValue = "true")
@RequiredArgsConstructor
public class RegistrationStateScheduledTask {

  private static final Logger LOG = LoggerFactory.getLogger(RegistrationStateScheduledTask.class);

  public static final String ENABLED_PROPERTY = "app.scheduling.registration-state-handler.enabled";

  private final RegistrationRepository registrationRepository;

  @Value("${app.v2.enabled}")
  private boolean v2Enabled;

  @Scheduled(initialDelayString = "PT80S", fixedDelayString = "PT60S")
  @SchedulerLock(name = "registrationStateHandler", lockAtLeastFor = "PT30S", lockAtMostFor = "PT5M")
  public void expireRegistrations() {
    if (!v2Enabled) {
      return;
    }

    try {
      logExpired("Started registrations set to EXPIRED_NOT_SUBMITTED", registrationRepository.expireNotSubmitted());
      logExpired("Submitted registrations set to EXPIRED_NOT_PAID", registrationRepository.expireNotPaid());
      logExpired("Queued registrations set to EXPIRED_QUEUE", registrationRepository.expireQueue());
    } catch (final Exception e) {
      LOG.error("Registration state handler failed [ERROR_SCHEDULED_TASK]", e);
    }
  }

  private static void logExpired(final String message, final List<Long> ids) {
    if (!ids.isEmpty()) {
      LOG.info("{}: {}", message, ids);
    }
  }
}
