package fi.oph.yki.scheduled;

import fi.oph.yki.config.Constants;
import fi.oph.yki.model.RuntimeFlag;
import fi.oph.yki.repository.RuntimeFlagRepository;
import fi.oph.yki.repository.ShedLockRepository;
import fi.oph.yki.repository.TaskLockRepository;
import java.time.Duration;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.lang.NonNull;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ScheduledTaskMonitor {

  private static final Logger LOG = LoggerFactory.getLogger(ScheduledTaskMonitor.class);

  private static final String LOCK_AT_LEAST = "PT1S";
  private static final String LOCK_AT_MOST = "PT4M";

  private static final String LEGACY_QUEUE_HANDLER = "REGISTRATION_QUEUE_HANDLER";
  private static final String QUEUE_HANDLER = "registrationQueueHandler";

  // task interval values from yki-repo
  private static final Map<String, Duration> MONITORED_TASKS = Map.of(
    LEGACY_QUEUE_HANDLER,
    Duration.ofMinutes(10), // interval: 29s (legacy), 60s (this backend)
    "REGISTRATION_STATE_HANDLER",
    Duration.ofMinutes(10), // interval: 59s
    "PERSONS_SYNC_HANDLER",
    Duration.ofMinutes(20), // interval: 179s
    "PARTICIPANTS_SYNC_HANDLER",
    Duration.ofHours(3), // interval: 59min
    "EXAM_SESSION_STATISTICS_HANDLER",
    Duration.ofHours(3) // interval: 57min
  );

  // Java @Scheduled tasks locked via ShedLock (table `shedlock`), not the legacy `task_lock`
  // table the map above reads from. These run unconditionally regardless of the
  // app.solki.*-enabled flags (which only gate whether SolkiService actually calls out to
  // SOLKI), so they're always safe to monitor.
  private static final Map<String, Duration> MONITORED_SHEDLOCK_TASKS = Map.of(
    "personsSyncHandler",
    Duration.ofMinutes(20), // interval: 179s
    "participantsSyncHandler",
    Duration.ofHours(3), // interval: 59min
    "examSessionSolkiSyncHandler",
    Duration.ofHours(3), // interval: 59min
    "syncOnrPersonDataHandler",
    Duration.ofHours(3) // interval: 60min
  );

  private final TaskLockRepository taskLockRepository;
  private final ShedLockRepository shedLockRepository;
  private final RuntimeFlagRepository runtimeFlagRepository;

  @Value("${app.scheduling.abandoned-registration-cleanup.enabled:false}")
  private boolean abandonedRegistrationCleanupEnabled;

  private final long startedAtNanos = System.nanoTime();
  private static final Duration CLEANUP_MAX_AGE = Duration.ofHours(26);

  @Scheduled(cron = Constants.SCHEDULED_TASK_MONITOR_CRON)
  @SchedulerLock(name = "scheduledTaskMonitor", lockAtLeastFor = LOCK_AT_LEAST, lockAtMostFor = LOCK_AT_MOST)
  public void monitorScheduledTasks() {
    LOG.info("Monitoring scheduled tasks");
    final boolean queueHandlerOwnedByThisBackend = isOwnedByThisBackend(RuntimeFlag.REGISTRATION_QUEUE_HANDLER_OWNER);
    MONITORED_TASKS.forEach((@NonNull final String task, final Duration maxAge) -> {
      if (LEGACY_QUEUE_HANDLER.equals(task) && queueHandlerOwnedByThisBackend) {
        checkAge(QUEUE_HANDLER, maxAge, shedLockRepository.findAgeInSeconds(QUEUE_HANDLER), "shedlock");
      } else {
        checkAge(task, maxAge, taskLockRepository.findAgeInSeconds(task), "task_lock");
      }
    });
    MONITORED_SHEDLOCK_TASKS.forEach((@NonNull final String task, final Duration maxAge) ->
      checkAge(task, maxAge, shedLockRepository.findAgeInSeconds(task), "shedlock")
    );
    // The cleanup task takes its lock also when v2 is off, so only the scheduling property matters here.
    if (abandonedRegistrationCleanupEnabled) {
      final String task = AbandonedRegistrationCleanupScheduledTask.LOCK_NAME;
      final Double age = shedLockRepository.findAgeInSeconds(task);
      // The first daily cron may be almost 25 hours away across the autumn DST change.
      // Existing lock rows are still checked immediately, including after a restart.
      if (age != null || System.nanoTime() - startedAtNanos > CLEANUP_MAX_AGE.toNanos()) {
        checkAge(task, CLEANUP_MAX_AGE, age, "shedlock");
      }
    }
  }

  // Age is computed by the database itself (CURRENT_TIMESTAMP - last run, in the same query) so
  // this comparison can't be thrown off by the JVM's and the database's clocks disagreeing on
  // timezone - which previously caused false "stale" alerts here.
  private void checkAge(final String task, final Duration maxAge, final Double ageInSeconds, final String table) {
    if (ageInSeconds == null) {
      LOG.error("Scheduled task {} not found in {} [ERROR_SCHEDULED_TASK]", task, table);
    } else if (ageInSeconds > maxAge.getSeconds()) {
      LOG.error(
        "Scheduled task {} has not run in over {} [ERROR_SCHEDULED_TASK]",
        task,
        formatDuration(Duration.ofSeconds(ageInSeconds.longValue()))
      );
    }
  }

  // Duration.toString() gives the ISO-8601 form (e.g. "PT3H3M21S"), which isn't pleasant to read
  // in an alert log.
  private static String formatDuration(final Duration duration) {
    final long days = duration.toDaysPart();
    final long hours = duration.toHoursPart();
    final long minutes = duration.toMinutesPart();
    final long seconds = duration.toSecondsPart();
    final StringBuilder result = new StringBuilder();
    if (days > 0) {
      result.append(days).append("d ");
    }
    if (days > 0 || hours > 0) {
      result.append(hours).append("h ");
    }
    if (days > 0 || hours > 0 || minutes > 0) {
      result.append(minutes).append("m ");
    }
    result.append(seconds).append("s");
    return result.toString();
  }

  private boolean isOwnedByThisBackend(final String ownerFlag) {
    return runtimeFlagRepository
      .findById(ownerFlag)
      .map(flag -> RuntimeFlag.OWNER_JAVA.equals(flag.getValue()))
      .orElse(false);
  }
}
