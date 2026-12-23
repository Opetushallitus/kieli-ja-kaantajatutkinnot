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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

class AbandonedRegistrationCleanupScheduledTaskTest {

  private AbandonedRegistrationCleanupService service;
  private AbandonedRegistrationCleanupScheduledTask task;

  @BeforeEach
  void setup() {
    service = mock(AbandonedRegistrationCleanupService.class);
    task = new AbandonedRegistrationCleanupScheduledTask(service);
    ReflectionTestUtils.setField(task, "v2Enabled", true);
  }

  @ParameterizedTest
  @CsvSource(value = { "NULL,0", "false,0", "true,1" }, nullValues = "NULL")
  void testRegistersSchedulerOnlyWhenEnabled(final String cleanupEnabled, final int expectedBeans) {
    var context = new ApplicationContextRunner()
      .withUserConfiguration(AbandonedRegistrationCleanupScheduledTask.class)
      .withBean(AbandonedRegistrationCleanupService.class, () -> service)
      .withPropertyValues("app.v2.enabled=true");
    if (cleanupEnabled != null) {
      context =
        context.withPropertyValues(AbandonedRegistrationCleanupScheduledTask.ENABLED_PROPERTY + "=" + cleanupEnabled);
    }
    context.run(c ->
      assertEquals(expectedBeans, c.getBeansOfType(AbandonedRegistrationCleanupScheduledTask.class).size())
    );
    verifyNoInteractions(service);
  }

  @Test
  void testDoesNothingWhenV2IsDisabled() {
    ReflectionTestUtils.setField(task, "v2Enabled", false);

    task.action();

    verifyNoInteractions(service);
  }

  @Test
  void testAdvancesPastSkippedBatchesUntilNothingIsInspected() {
    when(service.cleanupBatch(any(), eq(0L))).thenReturn(new BatchResult(100, 100, 0, 0, 0, 100));
    when(service.cleanupBatch(any(), eq(100L))).thenReturn(new BatchResult(101, 1, 1, 1, 0, 0));
    when(service.cleanupBatch(any(), eq(101L))).thenReturn(empty(101));

    task.action();

    final var order = inOrder(service);
    order.verify(service).cleanupBatch(any(), eq(0L));
    order.verify(service).cleanupBatch(any(), eq(100L));
    order.verify(service).cleanupBatch(any(), eq(101L));
    order.verifyNoMoreInteractions();
  }

  @Test
  void testBoundsTheNumberOfBatchesAndRestartsAtBeginningOnNextRun() {
    when(service.cleanupBatch(any(), anyLong()))
      .thenAnswer(invocation -> {
        final long afterId = invocation.getArgument(1);
        return new BatchResult(afterId + 100, 100, 100, 0, 0, 0);
      });

    task.action();

    verify(service, times(AbandonedRegistrationCleanupScheduledTask.MAX_BATCHES)).cleanupBatch(any(), anyLong());

    clearInvocations(service);
    when(service.cleanupBatch(any(), eq(0L))).thenReturn(empty(0));

    task.action();

    verify(service).cleanupBatch(any(), eq(0L));
    verifyNoMoreInteractions(service);
  }

  @Test
  void testStopsAfterFailureAndRetriesOnNextRun() {
    when(service.cleanupBatch(any(), eq(0L))).thenThrow(new IllegalStateException("test failure")).thenReturn(empty(0));

    assertDoesNotThrow(task::action);
    assertDoesNotThrow(task::action);

    verify(service, times(2)).cleanupBatch(any(), eq(0L));
    verifyNoMoreInteractions(service);
  }

  private static BatchResult empty(final long lastId) {
    return new BatchResult(lastId, 0, 0, 0, 0, 0);
  }
}
