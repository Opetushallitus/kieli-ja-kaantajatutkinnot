package fi.oph.yki.scheduled;

import fi.oph.yki.service.AbandonedRegistrationCleanupService;
import fi.oph.yki.service.AbandonedRegistrationCleanupService.BatchResult;
import java.time.Duration;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes registrations that were started but never filled in, once two months have passed since
 * the exam date, together with their draft data and the identities nothing else references. The
 * legacy backend has no equivalent task. Runs nightly in batches that commit independently; a run
 * stops at the batch or time limit and continues from the beginning on the next night.
 */
@Component
@ConditionalOnProperty(name = AbandonedRegistrationCleanupScheduledTask.ENABLED_PROPERTY, havingValue = "true")
@RequiredArgsConstructor
public class AbandonedRegistrationCleanupScheduledTask {

  private static final Logger LOG = LoggerFactory.getLogger(AbandonedRegistrationCleanupScheduledTask.class);
  private static final String LOCK_AT_LEAST = "PT1M";
  private static final String LOCK_AT_MOST = "PT10M";

  public static final String ENABLED_PROPERTY = "app.scheduling.abandoned-registration-cleanup.enabled";
  public static final String LOCK_NAME = "abandonedRegistrationCleanup";
  public static final int MAX_BATCHES = 100;
  public static final Duration MAX_RUN_DURATION = Duration.ofMinutes(4);

  private final AbandonedRegistrationCleanupService service;

  @Value("${app.v2.enabled}")
  private boolean v2Enabled;

  @Scheduled(cron = "0 15 2 * * *")
  @SchedulerLock(name = LOCK_NAME, lockAtLeastFor = LOCK_AT_LEAST, lockAtMostFor = LOCK_AT_MOST)
  public void action() {
    // Checked inside the lock, not with @ConditionalOnProperty: the lock is still taken, so
    // ScheduledTaskMonitor sees the task run also when v2 is off.
    if (!v2Enabled) {
      return;
    }

    try {
      cleanupAbandonedRegistrations();
    } catch (final Exception e) {
      // Earlier batches have committed; the failed batch rolls back and is retried next run.
      LOG.error("Abandoned registration cleanup failed [ERROR_SCHEDULED_TASK]", e);
    }
  }

  private void cleanupAbandonedRegistrations() {
    final long startedAt = System.nanoTime();
    final LocalDate today = LocalDate.now();

    long afterId = 0;
    int registrations = 0;
    int identities = 0;
    int skipped = 0;
    boolean runLimitReached = true;
    for (int batch = 0; batch < MAX_BATCHES && System.nanoTime() - startedAt < MAX_RUN_DURATION.toNanos(); batch++) {
      final BatchResult result = service.cleanupBatch(today, afterId);
      if (result.inspected() == 0) {
        runLimitReached = false;
        break;
      }
      afterId = result.lastId();
      registrations += result.registrations();
      identities += result.identities();
      skipped += result.skipped();
      LOG.info(
        "Abandoned registration cleanup committed batch: {} registrations, {} identities, {} retained identities, " +
        "{} candidates skipped after rechecking eligibility and references",
        result.registrations(),
        result.identities(),
        result.retainedIdentities(),
        result.skipped()
      );
    }

    LOG.info(
      "Abandoned registration cleanup deleted {} registration(s) and {} identities, skipped {} candidate(s) in {} ms{}",
      registrations,
      identities,
      skipped,
      (System.nanoTime() - startedAt) / 1_000_000,
      runLimitReached ? "; stopped at the run limit, remaining candidates are retried next run" : ""
    );
  }
}
