package fi.oph.yki.scheduled;

import fi.oph.yki.repository.RegistrationRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Port of the legacy registration-state-handler (yki repo, src/yki/job/scheduled_tasks.clj), which
 * sets EXPIRED for all three causes. This one sets EXPIRED_NOT_SUBMITTED, EXPIRED_NOT_PAID or
 * EXPIRED_QUEUE instead, so it stays off until both backends and the frontends handle those states,
 * and the legacy handler is turned off at the same time.
 */
@Component
@RequiredArgsConstructor
public class RegistrationStateScheduledTask {

  private static final Logger LOG = LoggerFactory.getLogger(RegistrationStateScheduledTask.class);

  private final RegistrationRepository registrationRepository;

  @Value("${app.scheduling.registration-state-handler.enabled}")
  private boolean enabled;

  @Scheduled(initialDelayString = "PT80S", fixedDelayString = "PT60S")
  @SchedulerLock(name = "registrationStateHandler", lockAtLeastFor = "PT30S", lockAtMostFor = "PT5M")
  public void expireRegistrations() {
    // Checked inside the lock, as in PersonOnrDataSyncScheduledTask: the lock is still taken, so
    // ScheduledTaskMonitor can see the task run also when it is off.
    if (!enabled) {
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
