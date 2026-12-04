package fi.oph.yki.service;

import fi.oph.yki.model.OrganizerCompensationRate;
import fi.oph.yki.model.OrganizerCompensationSchedule;
import fi.oph.yki.model.type.ExamSessionType;
import fi.oph.yki.model.type.PartialExamType;
import fi.oph.yki.repository.OrganizerCompensationScheduleRepository;
import fi.oph.yki.repository.PaymentReportProjection;
import fi.oph.yki.util.exception.APIException;
import fi.oph.yki.util.exception.APIExceptionType;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrganizerCompensationService {

  private final OrganizerCompensationScheduleRepository scheduleRepository;

  @Transactional(readOnly = true)
  public Map<Long, BigDecimal> getCompensations(final Collection<PaymentReportProjection> registrations) {
    final Map<Long, BigDecimal> compensations = new LinkedHashMap<>();
    final List<OrganizerCompensationSchedule> schedules = registrations
        .stream()
        .anyMatch(row -> !row.getFreeRegistration())
      ? scheduleRepository.findAllByOrderByEffectiveFromAsc()
      : List.of();

    for (final PaymentReportProjection registration : registrations) {
      compensations.put(
        registration.getRegistrationId(),
        registration.getFreeRegistration() ? BigDecimal.ZERO : organizerCompensation(registration, schedules)
      );
    }
    return compensations;
  }

  private BigDecimal organizerCompensation(
    final PaymentReportProjection registration,
    final List<OrganizerCompensationSchedule> schedules
  ) {
    // The earliest schedule also covers exams before its effective date.
    final OrganizerCompensationSchedule schedule = schedules
      .stream()
      .filter(candidate -> !candidate.getEffectiveFrom().isAfter(registration.getExamDate()))
      .reduce((first, second) -> second)
      .orElseGet(() -> schedules.stream().findFirst().orElseThrow(() -> missingCompensation(registration)));
    final OrganizerCompensationRate rate = schedule
      .getRates()
      .stream()
      .filter(candidate ->
        candidate.getLanguageCode().equals(registration.getLanguageCode()) &&
        candidate.getLevelCode().equals(registration.getLevelCode())
      )
      .findFirst()
      .orElseThrow(() -> missingCompensation(registration));

    final ExamSessionType examSessionType = ExamSessionType.valueOf(registration.getExamSessionType());
    final PartialExamType partialExamType = PartialExamType.valueOf(registration.getPartialExamType());
    return switch (examSessionType) {
      case FULL -> rate.getFullExam();
      case READ_SPEAK -> switch (partialExamType) {
        case ALL_PARTS -> rate.getRead().add(rate.getSpeak());
        case READ -> rate.getRead();
        case SPEAK -> rate.getSpeak();
        default -> throw uncompensated(examSessionType, partialExamType);
      };
      case LISTEN_WRITE -> switch (partialExamType) {
        case ALL_PARTS -> rate.getListen().add(rate.getWrite());
        case LISTEN -> rate.getListen();
        case WRITE -> rate.getWrite();
        default -> throw uncompensated(examSessionType, partialExamType);
      };
    };
  }

  private APIException missingCompensation(final PaymentReportProjection registration) {
    log.error(
      "Missing organizer compensation for exam date {}, language {} and level {}",
      registration.getExamDate(),
      registration.getLanguageCode(),
      registration.getLevelCode()
    );
    return new APIException(APIExceptionType.PAYMENT_REPORT_COMPENSATION_MISSING);
  }

  private static IllegalArgumentException uncompensated(
    final ExamSessionType examSessionType,
    final PartialExamType partialExamType
  ) {
    return new IllegalArgumentException(
      "No organizer compensation for partial exam type " + partialExamType + " in a " + examSessionType + " session"
    );
  }
}
