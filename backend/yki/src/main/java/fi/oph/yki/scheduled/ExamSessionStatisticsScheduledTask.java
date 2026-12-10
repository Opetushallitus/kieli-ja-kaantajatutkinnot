package fi.oph.yki.scheduled;

import fi.oph.yki.repository.ExamSessionRepository;
import fi.oph.yki.service.ExamSessionStatisticsService;
import java.util.List;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Port of the legacy exam-session-statistics-handler (yki repo, src/yki/job/scheduled_tasks.clj).
 * Both backends write exam_session_statistics while legacy still runs, without an owner flag. That
 * is safe because a run continues from the newest row, whichever backend wrote it: a second writer
 * only adds rows, each with correct values, and the clerk statistics read the highest values of all
 * rows (RegistrationRepository#findStatisticsRows). See {@link ExamSessionStatisticsService} for
 * what this needs from the rules.
 */
@Component
@RequiredArgsConstructor
public class ExamSessionStatisticsScheduledTask {

  private static final Logger LOG = LoggerFactory.getLogger(ExamSessionStatisticsScheduledTask.class);
  // Legacy tries every 30 minutes with a 57-minute lock, so it runs about once an hour.
  private static final String LOCK_AT_LEAST = "PT57M";
  private static final String LOCK_AT_MOST = "PT2H";

  private final ExamSessionRepository examSessionRepository;
  private final ExamSessionStatisticsService examSessionStatisticsService;

  @Value("${app.v2.enabled}")
  private boolean v2Enabled;

  @Scheduled(fixedRate = 3600, initialDelay = 60, timeUnit = TimeUnit.SECONDS)
  @SchedulerLock(name = "examSessionStatisticsHandler", lockAtLeastFor = LOCK_AT_LEAST, lockAtMostFor = LOCK_AT_MOST)
  public void updateStatistics() {
    // Checked inside the lock, not with @ConditionalOnProperty: the lock is still taken, so
    // ScheduledTaskMonitor sees the task run also when v2 is off.
    if (!v2Enabled) {
      return;
    }

    try {
      final List<Long> examSessionIds = examSessionRepository.findExamSessionIdsForStatistics();
      LOG.info("Exam session statistics found {} exam session(s) to update", examSessionIds.size());

      // As legacy: one failing exam session stops the run (scheduled_tasks.clj:388-399).
      examSessionIds.forEach(examSessionStatisticsService::updateStatistics);
    } catch (final Exception e) {
      LOG.error("Exam session statistics update failed [ERROR_SCHEDULED_TASK]", e);
    }
  }
}
