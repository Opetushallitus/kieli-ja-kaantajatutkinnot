package fi.oph.yki.scheduled;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import fi.oph.yki.service.AbandonedRegistrationCleanupService;
import fi.oph.yki.service.AbandonedRegistrationCleanupService.BatchResult;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AbandonedRegistrationCleanupScheduledTaskTest {

  private final AbandonedRegistrationCleanupService service = mock(AbandonedRegistrationCleanupService.class);

  @ParameterizedTest
  @CsvSource(
    value = {
      "NULL,NULL,0",
      "NULL,false,0",
      "NULL,true,0",
      "false,NULL,0",
      "false,false,0",
      "false,true,0",
      "true,NULL,0",
      "true,false,0",
      "true,true,1",
    },
    nullValues = "NULL"
  )
  void registersSchedulerOnlyWhenBothFlagsAreEnabled(
    final String cleanupEnabled,
    final String v2Enabled,
    final int expectedBeans
  ) {
    var context = new ApplicationContextRunner()
      .withUserConfiguration(AbandonedRegistrationCleanupScheduledTask.class)
      .withBean(AbandonedRegistrationCleanupService.class, () -> service);
    if (cleanupEnabled != null) {
      context =
        context.withPropertyValues(AbandonedRegistrationCleanupScheduledTask.ENABLED_PROPERTY + "=" + cleanupEnabled);
    }
    if (v2Enabled != null) {
      context = context.withPropertyValues("app.v2.enabled=" + v2Enabled);
    }
    context.run(c ->
      assertEquals(expectedBeans, c.getBeansOfType(AbandonedRegistrationCleanupScheduledTask.class).size())
    );
    verifyNoInteractions(service);
  }

  @Test
  void usesHelsinkiDateAndAdvancesPastSkippedBatches() {
    final LocalDate today = LocalDate.of(2026, 12, 19);
    when(service.cleanupBatch(today, 0)).thenReturn(new BatchResult(100, 100, 0, 0, 0, 0, 0, 0, 0, 0, 100));
    when(service.cleanupBatch(today, 100)).thenReturn(new BatchResult(101, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0));
    when(service.cleanupBatch(today, 101)).thenReturn(empty(101));

    task(() -> 0L).action();

    final var order = inOrder(service);
    order.verify(service).cleanupBatch(today, 0);
    order.verify(service).cleanupBatch(today, 100);
    order.verify(service).cleanupBatch(today, 101);
    order.verifyNoMoreInteractions();
  }

  @Test
  void stopsBeforeStartingAnotherBatchWhenTimeBudgetExpires() {
    final AtomicLong elapsed = new AtomicLong();
    when(service.cleanupBatch(any(), anyLong()))
      .thenAnswer(invocation -> {
        elapsed.set(AbandonedRegistrationCleanupScheduledTask.MAX_RUN_DURATION.toNanos());
        return new BatchResult(100, 100, 100, 0, 0, 0, 0, 0, 0, 0, 0);
      });

    task(elapsed::get).action();

    verify(service, times(1)).cleanupBatch(any(), anyLong());
  }

  @Test
  void boundsTheNumberOfBatchesAndRestartsAtBeginningOnNextRun() {
    when(service.cleanupBatch(any(), anyLong()))
      .thenAnswer(invocation -> {
        final long afterId = invocation.getArgument(1);
        return new BatchResult(afterId + 100, 100, 100, 0, 0, 0, 0, 0, 0, 0, 0);
      });
    task(() -> 0L).action();
    verify(service, times(AbandonedRegistrationCleanupScheduledTask.MAX_BATCHES)).cleanupBatch(any(), anyLong());
    clearInvocations(service);
    when(service.cleanupBatch(any(), eq(0L))).thenReturn(empty(0));
    task(() -> 0L).action();
    verify(service).cleanupBatch(any(), eq(0L));
    verifyNoMoreInteractions(service);
  }

  @Test
  void stopsAfterFailureAndRetriesOnNextRun() {
    when(service.cleanupBatch(any(), eq(0L))).thenThrow(new IllegalStateException("test failure")).thenReturn(empty(0));
    final var task = task(() -> 0L);
    assertDoesNotThrow(task::action);
    assertDoesNotThrow(task::action);
    verify(service, times(2)).cleanupBatch(any(), eq(0L));
    verifyNoMoreInteractions(service);
  }

  private AbandonedRegistrationCleanupScheduledTask task(final LongSupplier nanoTime) {
    return new AbandonedRegistrationCleanupScheduledTask(
      service,
      Clock.fixed(Instant.parse("2026-12-18T22:30:00Z"), ZoneOffset.UTC),
      nanoTime
    );
  }

  private static BatchResult empty(final long lastId) {
    return new BatchResult(lastId, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
  }
}
