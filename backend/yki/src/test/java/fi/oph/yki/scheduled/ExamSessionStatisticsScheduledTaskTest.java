package fi.oph.yki.scheduled;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import fi.oph.yki.repository.ExamSessionRepository;
import fi.oph.yki.service.ExamSessionStatisticsService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

class ExamSessionStatisticsScheduledTaskTest {

  private ExamSessionRepository examSessionRepository;
  private ExamSessionStatisticsService examSessionStatisticsService;
  private ExamSessionStatisticsScheduledTask task;

  @BeforeEach
  void setup() {
    examSessionRepository = Mockito.mock(ExamSessionRepository.class);
    examSessionStatisticsService = Mockito.mock(ExamSessionStatisticsService.class);
    task = new ExamSessionStatisticsScheduledTask(examSessionRepository, examSessionStatisticsService);
    ReflectionTestUtils.setField(task, "v2Enabled", true);
  }

  @Test
  void updatesEveryExamSessionFound() {
    Mockito.when(examSessionRepository.findExamSessionIdsForStatistics()).thenReturn(List.of(1L, 2L));

    task.updateStatistics();

    Mockito.verify(examSessionStatisticsService).updateStatistics(1L);
    Mockito.verify(examSessionStatisticsService).updateStatistics(2L);
  }

  @Test
  void stopsRunWhenOneExamSessionFails() {
    Mockito.when(examSessionRepository.findExamSessionIdsForStatistics()).thenReturn(List.of(1L, 2L));
    Mockito
      .doThrow(new RuntimeException("Database is not available"))
      .when(examSessionStatisticsService)
      .updateStatistics(1L);

    assertDoesNotThrow(() -> task.updateStatistics());

    Mockito.verify(examSessionStatisticsService, Mockito.never()).updateStatistics(2L);
  }

  @Test
  void doesNothingWhenV2IsDisabled() {
    ReflectionTestUtils.setField(task, "v2Enabled", false);

    task.updateStatistics();

    Mockito.verifyNoInteractions(examSessionRepository, examSessionStatisticsService);
  }
}
