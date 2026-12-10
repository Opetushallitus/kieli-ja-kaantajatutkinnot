package fi.oph.yki.service;

import fi.oph.yki.model.ExamSessionStatistics;
import fi.oph.yki.model.RegistrationChangeEvent;
import fi.oph.yki.model.type.RegistrationKind;
import fi.oph.yki.model.type.RegistrationState;
import fi.oph.yki.repository.ExamSessionRepository;
import fi.oph.yki.repository.ExamSessionStatisticsRepository;
import fi.oph.yki.repository.RegistrationChangeEventRepository;
import fi.oph.yki.repository.RegistrationRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Port of the legacy exam-session-statistics-handler (yki repo, src/yki/job/scheduled_tasks.clj).
 * Each run adds a row with the full state of an exam session: the counts now, their highest values
 * and when they were reached, and the last change event applied. Rows are never updated.
 *
 * <p>The legacy job writes the same table, and a run continues from the newest row whichever backend
 * wrote it. So the rules here must stay the same as legacy {@code statistics+event->statistics}
 * while both run, also where legacy is odd.
 */
@Service
@RequiredArgsConstructor
public class ExamSessionStatisticsService {

  private static final Logger LOG = LoggerFactory.getLogger(ExamSessionStatisticsService.class);

  private static final List<RegistrationState> PARTICIPANT_STATES = List.of(
    RegistrationState.STARTED,
    RegistrationState.SUBMITTED,
    RegistrationState.COMPLETED
  );
  private static final List<RegistrationState> QUEUE_STATES = List.of(
    RegistrationState.STARTED,
    RegistrationState.SUBMITTED
  );

  private final ExamSessionRepository examSessionRepository;
  private final ExamSessionStatisticsRepository examSessionStatisticsRepository;
  private final RegistrationChangeEventRepository registrationChangeEventRepository;
  private final RegistrationRepository registrationRepository;

  @Transactional
  public void updateStatistics(final long examSessionId) {
    final Optional<ExamSessionStatistics> previous = examSessionStatisticsRepository.findFirstByExamSessionIdOrderByIdDesc(
      examSessionId
    );
    if (previous.isEmpty()) {
      examSessionStatisticsRepository.save(initialStatistics(examSessionId));
      return;
    }

    final Long lastProcessedEventId = previous.get().getLastProcessedEventId();
    final List<RegistrationChangeEvent> changeEvents = registrationChangeEventRepository.findForExamSessionAfter(
      examSessionId,
      lastProcessedEventId == null ? -1 : lastProcessedEventId
    );
    if (changeEvents.isEmpty()) {
      return;
    }

    // As legacy: a skipped event that is the newest is read again in every run (scheduled_tasks.clj:337-339).
    final ExamSessionStatistics statistics = copyOf(previous.get());
    changeEvents.forEach(changeEvent -> apply(statistics, examSessionId, changeEvent));
    examSessionStatisticsRepository.save(statistics);
  }

  private ExamSessionStatistics initialStatistics(final long examSessionId) {
    // As legacy: only ADMISSION (queries.sql:2176). No code writes POST_ADMISSION or OTHER since yki 8a19149.
    final int participants = registrationRepository.countByExamSessionIdAndKindAndStateIn(
      examSessionId,
      RegistrationKind.ADMISSION,
      PARTICIPANT_STATES
    );
    final int queue = registrationRepository.countByExamSessionIdAndKindAndStateIn(
      examSessionId,
      RegistrationKind.QUEUE,
      QUEUE_STATES
    );
    final LocalDateTime now = LocalDateTime.now();

    final ExamSessionStatistics statistics = new ExamSessionStatistics();
    statistics.setExamSession(examSessionRepository.getReferenceById(examSessionId));
    // Legacy leaves created_at to the database default (queries.sql:2189). Java sets it, as change event writers do.
    statistics.setCreatedAt(now);
    statistics.setParticipants(participants);
    statistics.setMaxParticipantCount(participants);
    statistics.setMaxParticipantsAt(now);
    statistics.setQueue(queue);
    statistics.setMaxQueueCount(queue);
    statistics.setMaxQueueAt(now);
    // TODO: As legacy, so events before this row count twice (session created during registration). Fix both backends?
    statistics.setLastProcessedEventId(null);

    return statistics;
  }

  private static ExamSessionStatistics copyOf(final ExamSessionStatistics previous) {
    final ExamSessionStatistics statistics = new ExamSessionStatistics();
    statistics.setExamSession(previous.getExamSession());
    statistics.setCreatedAt(LocalDateTime.now());
    statistics.setParticipants(previous.getParticipants());
    statistics.setMaxParticipantCount(previous.getMaxParticipantCount());
    statistics.setMaxParticipantsAt(previous.getMaxParticipantsAt());
    statistics.setQueue(previous.getQueue());
    statistics.setMaxQueueCount(previous.getMaxQueueCount());
    statistics.setMaxQueueAt(previous.getMaxQueueAt());
    statistics.setLastProcessedEventId(previous.getLastProcessedEventId());

    return statistics;
  }

  /** Legacy throws on an event it has no rule for, logs it and goes on without it. */
  private static void apply(
    final ExamSessionStatistics statistics,
    final long examSessionId,
    final RegistrationChangeEvent changeEvent
  ) {
    final Integer participantChange = participantChange(changeEvent, examSessionId);
    final Integer queueChange = queueChange(changeEvent);
    if (participantChange == null || queueChange == null) {
      LOG.error(
        "Exam session statistics skipped change event {}: no rule for {} with kind {}",
        changeEvent.getId(),
        changeEvent.getEvent(),
        changeEvent.getRegistrationKind()
      );
      return;
    }

    final int participants = statistics.getParticipants() + participantChange;
    final int queue = statistics.getQueue() + queueChange;
    // A count only becomes the new highest when it is higher, so on a tie the earlier time stays.
    if (statistics.getMaxParticipantCount() < participants) {
      statistics.setMaxParticipantCount(participants);
      statistics.setMaxParticipantsAt(changeEvent.getCreatedAt());
    }
    if (statistics.getMaxQueueCount() < queue) {
      statistics.setMaxQueueCount(queue);
      statistics.setMaxQueueAt(changeEvent.getCreatedAt());
    }
    statistics.setParticipants(participants);
    statistics.setQueue(queue);
    statistics.setLastProcessedEventId(changeEvent.getId());
  }

  /** Null when legacy has no rule for the event. Every kind other than QUEUE counts as a participant. */
  private static Integer participantChange(final RegistrationChangeEvent changeEvent, final long examSessionId) {
    if (changeEvent.getRegistrationKind() == RegistrationKind.QUEUE) {
      return 0;
    }
    return switch (changeEvent.getEvent()) {
      case "CREATE", "LIFT_FROM_QUEUE" -> 1;
      case "CANCEL", "EXPIRE" -> -1;
      // Into this session, or out of it.
      case "RELOCATE" -> changeEvent.getExamSessionId() == examSessionId ? 1 : -1;
      case "SUBMIT", "COMPLETE_PAYMENT" -> 0;
      default -> null;
    };
  }

  /** Null when legacy has no rule for the event. */
  private static Integer queueChange(final RegistrationChangeEvent changeEvent) {
    if (changeEvent.getRegistrationKind() != RegistrationKind.QUEUE) {
      return "LIFT_FROM_QUEUE".equals(changeEvent.getEvent()) ? -1 : 0;
    }
    return switch (changeEvent.getEvent()) {
      case "CREATE" -> 1;
      case "CANCEL", "EXPIRE" -> -1;
      case "SUBMIT" -> 0;
      default -> null;
    };
  }
}
