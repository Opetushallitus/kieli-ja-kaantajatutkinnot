package fi.oph.yki.scheduled;

import fi.oph.yki.service.AbandonedRegistrationCleanupService;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.function.LongSupplier;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
  name = { AbandonedRegistrationCleanupScheduledTask.ENABLED_PROPERTY, "app.v2.enabled" },
  havingValue = "true"
)
public class AbandonedRegistrationCleanupScheduledTask {

  public static final String ENABLED_PROPERTY = "app.scheduling.abandoned-registration-cleanup.enabled";
  public static final String LOCK_NAME = "abandonedRegistrationCleanup";
  static final Duration MAX_RUN_DURATION = Duration.ofMinutes(4);
  static final int MAX_BATCHES = 100;
  private static final ZoneId HELSINKI = ZoneId.of("Europe/Helsinki");
  private static final Logger LOG = LoggerFactory.getLogger(AbandonedRegistrationCleanupScheduledTask.class);

  private final AbandonedRegistrationCleanupService service;
  private final Clock clock;
  private final LongSupplier nanoTime;

  @Autowired
  public AbandonedRegistrationCleanupScheduledTask(final AbandonedRegistrationCleanupService service) {
    this(service, Clock.system(HELSINKI), System::nanoTime);
  }

  AbandonedRegistrationCleanupScheduledTask(
    final AbandonedRegistrationCleanupService service,
    final Clock clock,
    final LongSupplier nanoTime
  ) {
    this.service = service;
    this.clock = clock;
    this.nanoTime = nanoTime;
  }

  @Scheduled(cron = "0 15 2 * * *", zone = "Europe/Helsinki")
  @SchedulerLock(name = LOCK_NAME, lockAtLeastFor = "PT1M", lockAtMostFor = "PT10M")
  public void action() {
    final long startedAt = nanoTime.getAsLong();
    // One Helsinki date for the whole run, independent of the database/JVM default time zone.
    final LocalDate today = LocalDate.now(clock.withZone(HELSINKI));
    long afterId = 0;
    int registrations = 0;
    int identities = 0;
    int skipped = 0;
    try {
      for (
        int batch = 0;
        batch < MAX_BATCHES && nanoTime.getAsLong() - startedAt < MAX_RUN_DURATION.toNanos();
        batch++
      ) {
        final var result = service.cleanupBatch(today, afterId);
        if (result.inspected() == 0) {
          return;
        }
        afterId = result.lastId();
        registrations += result.registrations();
        identities += result.identities();
        skipped += result.skipped();
        LOG.info(
          "Abandoned registration cleanup committed batch: {} registrations, {} identities, {} retained identities, " +
          "{} login links, {} payment links, {} draft education records, {} change events, {} released tickets",
          result.registrations(),
          result.identities(),
          result.retainedIdentities(),
          result.loginLinks(),
          result.paymentLinks(),
          result.freeRegistrations(),
          result.changeEvents(),
          result.releasedTickets()
        );
        if (result.skipped() > 0) {
          LOG.warn(
            "Abandoned registration cleanup skipped {} inconsistent registrations through id {} [ERROR_SCHEDULED_TASK]",
            result.skipped(),
            afterId
          );
        }
      }
      LOG.warn("Abandoned registration cleanup reached its run limit; remaining candidates will be retried next run");
    } catch (final Exception e) {
      // Earlier batches have committed; the failed batch rolls back and is retried next run.
      LOG.error("Abandoned registration cleanup failed after id {} [ERROR_SCHEDULED_TASK]", afterId, e);
    } finally {
      LOG.info(
        "Abandoned registration cleanup finished: {} registrations, {} identities, {} skipped in {} ms",
        registrations,
        identities,
        skipped,
        (nanoTime.getAsLong() - startedAt) / 1_000_000
      );
    }
  }
}
