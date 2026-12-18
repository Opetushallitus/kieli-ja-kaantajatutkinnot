package fi.oph.yki.scheduled;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import fi.oph.yki.model.RuntimeFlag;
import fi.oph.yki.repository.RuntimeFlagRepository;
import fi.oph.yki.repository.ShedLockRepository;
import fi.oph.yki.repository.TaskLockRepository;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

class ScheduledTaskMonitorTest {

  @ParameterizedTest
  @CsvSource({ "false,false", "false,true", "true,false" })
  void testDoesNotMonitorCleanupWhenEitherFlagIsDisabled(final boolean cleanupEnabled, final boolean v2Enabled) {
    final ShedLockRepository repository = mockShedLockRepository(null);
    final ScheduledTaskMonitor monitor = new ScheduledTaskMonitor(
      mockTaskLockRepository(1.0),
      repository,
      runtimeFlagRepository(null)
    );
    ReflectionTestUtils.setField(monitor, "abandonedRegistrationCleanupEnabled", cleanupEnabled);
    ReflectionTestUtils.setField(monitor, "v2Enabled", v2Enabled);
    monitor.monitorScheduledTasks();
    verify(repository, never()).findAgeInSeconds(AbandonedRegistrationCleanupScheduledTask.LOCK_NAME);
  }

  @ParameterizedTest
  @CsvSource(
    value = { "1,0,false", "90000,0,false", "93601,0,true", "NULL,0,false", "NULL,27,true" },
    nullValues = "NULL"
  )
  void testMonitorsEnabledCleanupWithDailyThresholdAndStartupGrace(
    final Double age,
    final int uptimeHours,
    final boolean expectedAlert
  ) {
    final ShedLockRepository repository = mockShedLockRepository(1.0);
    when(repository.findAgeInSeconds(AbandonedRegistrationCleanupScheduledTask.LOCK_NAME)).thenReturn(age);
    final ScheduledTaskMonitor monitor = new ScheduledTaskMonitor(
      mockTaskLockRepository(1.0),
      repository,
      runtimeFlagRepository(null)
    );
    ReflectionTestUtils.setField(monitor, "abandonedRegistrationCleanupEnabled", true);
    ReflectionTestUtils.setField(monitor, "v2Enabled", true);
    ReflectionTestUtils.setField(
      monitor,
      "startedAtNanos",
      System.nanoTime() - Duration.ofHours(uptimeHours).toNanos()
    );
    final Logger logger = (Logger) LoggerFactory.getLogger(ScheduledTaskMonitor.class);
    final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      monitor.monitorScheduledTasks();
      assertEquals(
        expectedAlert,
        appender.list
          .stream()
          .anyMatch(event -> event.getFormattedMessage().contains(AbandonedRegistrationCleanupScheduledTask.LOCK_NAME))
      );
    } finally {
      logger.detachAppender(appender);
      appender.stop();
    }
  }

  @Test
  void testRunsWithoutErrorWhenAllTasksAreFresh() {
    final TaskLockRepository taskLockRepository = mockTaskLockRepository(1.0);
    final ShedLockRepository shedLockRepository = mockShedLockRepository(1.0);

    new ScheduledTaskMonitor(taskLockRepository, shedLockRepository, runtimeFlagRepository(null))
      .monitorScheduledTasks();

    verify(taskLockRepository).findAgeInSeconds("REGISTRATION_QUEUE_HANDLER");
    verify(taskLockRepository).findAgeInSeconds("PERSONS_SYNC_HANDLER");
    verify(shedLockRepository).findAgeInSeconds("personsSyncHandler");
    verify(shedLockRepository).findAgeInSeconds("participantsSyncHandler");
    verify(shedLockRepository).findAgeInSeconds("examSessionSolkiSyncHandler");
    verify(shedLockRepository).findAgeInSeconds("syncOnrPersonDataHandler");
    verify(taskLockRepository, never()).findAgeInSeconds("SYNC_ONR_PARTICIPANT_DATA_HANDLER");
  }

  @Test
  void testRunsWithoutErrorWhenTasksAreStaleOrMissing() {
    // Large enough to exceed every monitored task's threshold.
    final TaskLockRepository taskLockRepository = mockTaskLockRepository(Duration.ofDays(1).toSeconds() * 1.0);
    final ShedLockRepository shedLockRepository = mockShedLockRepository(null);

    new ScheduledTaskMonitor(taskLockRepository, shedLockRepository, runtimeFlagRepository(null))
      .monitorScheduledTasks();

    verify(taskLockRepository).findAgeInSeconds("PERSONS_SYNC_HANDLER");
    verify(shedLockRepository).findAgeInSeconds("personsSyncHandler");
  }

  @ParameterizedTest
  @CsvSource(value = { "LEGACY", "NULL", "JAVE" }, nullValues = "NULL")
  void testMonitorsLegacyQueueHandlerUnlessThisBackendOwnsTheQueue(final String owner) {
    final TaskLockRepository taskLockRepository = mockTaskLockRepository(1.0);
    final ShedLockRepository shedLockRepository = mockShedLockRepository(1.0);

    new ScheduledTaskMonitor(taskLockRepository, shedLockRepository, runtimeFlagRepository(owner))
      .monitorScheduledTasks();

    verify(taskLockRepository).findAgeInSeconds("REGISTRATION_QUEUE_HANDLER");
    verify(taskLockRepository).findAgeInSeconds("REGISTRATION_STATE_HANDLER");
    verify(shedLockRepository, never()).findAgeInSeconds("registrationQueueHandler");
  }

  @Test
  void testMonitorsThisBackendsQueueHandlerOnceThisBackendOwnsTheQueue() {
    final TaskLockRepository taskLockRepository = mockTaskLockRepository(1.0);
    final ShedLockRepository shedLockRepository = mockShedLockRepository(1.0);

    new ScheduledTaskMonitor(taskLockRepository, shedLockRepository, runtimeFlagRepository(RuntimeFlag.OWNER_JAVA))
      .monitorScheduledTasks();

    verify(taskLockRepository, never()).findAgeInSeconds("REGISTRATION_QUEUE_HANDLER");
    verify(taskLockRepository).findAgeInSeconds("REGISTRATION_STATE_HANDLER");
    verify(shedLockRepository).findAgeInSeconds("registrationQueueHandler");
  }

  private static TaskLockRepository mockTaskLockRepository(final Double ageInSeconds) {
    final TaskLockRepository taskLockRepository = mock(TaskLockRepository.class);
    when(taskLockRepository.findAgeInSeconds(anyString())).thenReturn(ageInSeconds);
    return taskLockRepository;
  }

  private static ShedLockRepository mockShedLockRepository(final Double ageInSeconds) {
    final ShedLockRepository shedLockRepository = mock(ShedLockRepository.class);
    when(shedLockRepository.findAgeInSeconds(anyString())).thenReturn(ageInSeconds);
    return shedLockRepository;
  }

  private static RuntimeFlagRepository runtimeFlagRepository(final String owner) {
    return runtimeFlagRepository(RuntimeFlag.REGISTRATION_QUEUE_HANDLER_OWNER, owner);
  }

  private static RuntimeFlagRepository runtimeFlagRepository(final String flagName, final String owner) {
    final RuntimeFlagRepository runtimeFlagRepository = mock(RuntimeFlagRepository.class);
    if (owner != null) {
      final RuntimeFlag flag = new RuntimeFlag();
      flag.setName(flagName);
      flag.setValue(owner);
      when(runtimeFlagRepository.findById(flagName)).thenReturn(Optional.of(flag));
    }
    return runtimeFlagRepository;
  }
}
