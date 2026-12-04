package fi.oph.yki.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import fi.oph.yki.Factory;
import fi.oph.yki.PostgresTestcontainerConfig;
import fi.oph.yki.model.OrganizerCompensationSchedule;
import fi.oph.yki.model.type.ExamSessionType;
import fi.oph.yki.model.type.PartialExamType;
import fi.oph.yki.repository.OrganizerCompensationScheduleRepository;
import fi.oph.yki.repository.PaymentReportProjection;
import fi.oph.yki.util.exception.APIException;
import fi.oph.yki.util.exception.APIExceptionType;
import jakarta.annotation.Resource;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

@DataJpaTest
@ActiveProfiles("test-postgres")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestcontainerConfig.class)
class OrganizerCompensationServiceTest {

  private static final LocalDate EFFECTIVE_FROM = LocalDate.of(2026, 1, 1);

  @Resource
  private OrganizerCompensationScheduleRepository scheduleRepository;

  @Resource
  private TestEntityManager entityManager;

  private OrganizerCompensationService organizerCompensationService;

  @BeforeEach
  void setup() {
    organizerCompensationService = new OrganizerCompensationService(scheduleRepository);
  }

  @ParameterizedTest
  @CsvSource(
    {
      "FULL, PERUS, ALL_PARTS, 100",
      "FULL, KESKI, ALL_PARTS, 110",
      "FULL, YLIN, ALL_PARTS, 120",
      "READ_SPEAK, KESKI, ALL_PARTS, 75",
      "READ_SPEAK, KESKI, READ, 25",
      "READ_SPEAK, KESKI, SPEAK, 50",
      "LISTEN_WRITE, KESKI, ALL_PARTS, 66.50",
      "LISTEN_WRITE, KESKI, LISTEN, 26.50",
      "LISTEN_WRITE, KESKI, WRITE, 40",
    }
  )
  void testOrganizerCompensation(
    final ExamSessionType examSessionType,
    final String levelCode,
    final PartialExamType partialExamType,
    final BigDecimal expected
  ) {
    createSchedule(EFFECTIVE_FROM);
    final var registration = registration(1L, EFFECTIVE_FROM, "fin", levelCode, examSessionType, partialExamType);

    final Map<Long, BigDecimal> amounts = organizerCompensationService.getCompensations(List.of(registration));
    assertAmount(expected, amounts.get(1L));
  }

  @Test
  void testReportCanUseSeveralSchedulesWithInclusiveEffectiveDatesAndEarliestFallback() {
    final var later = entityManager.persist(Factory.organizerCompensationSchedule(LocalDate.of(2026, 7, 1)));
    final var laterRate = Factory.organizerCompensationRate(later, "fin", "KESKI");
    laterRate.setFullExam(new BigDecimal("125.75"));
    entityManager.persist(laterRate);
    createSchedule(EFFECTIVE_FROM);
    final var beforeFirst = fullRegistration(1L, EFFECTIVE_FROM.minusDays(1), "fin", "KESKI");
    final var beforeChange = fullRegistration(2L, LocalDate.of(2026, 6, 30), "fin", "KESKI");
    final var onChange = fullRegistration(3L, LocalDate.of(2026, 7, 1), "fin", "KESKI");
    final var afterChange = fullRegistration(4L, LocalDate.of(2027, 1, 1), "fin", "KESKI");
    clear();

    final var amounts = organizerCompensationService.getCompensations(
      List.of(beforeFirst, beforeChange, onChange, afterChange)
    );
    assertAmount(new BigDecimal("110"), amounts.get(1L));
    assertAmount(new BigDecimal("110"), amounts.get(2L));
    assertAmount(new BigDecimal("125.75"), amounts.get(3L));
    assertAmount(new BigDecimal("125.75"), amounts.get(4L));
  }

  @Test
  void testRatesVaryByLanguageAndLevelIncludingSubtests() {
    final var schedule = createSchedule(EFFECTIVE_FROM);
    final var swedish = Factory.organizerCompensationRate(schedule, "swe", "KESKI");
    swedish.setRead(new BigDecimal("35.50"));
    swedish.setSpeak(new BigDecimal("60"));
    entityManager.persist(swedish);
    final var basic = scheduleRepository
      .findAllByOrderByEffectiveFromAsc()
      .get(0)
      .getRates()
      .stream()
      .filter(rate -> rate.getLevelCode().equals("PERUS"))
      .findFirst()
      .orElseThrow();
    basic.setRead(new BigDecimal("20"));
    clear();

    final var amounts = organizerCompensationService.getCompensations(
      List.of(
        registration(1L, EFFECTIVE_FROM, "fin", "KESKI", ExamSessionType.READ_SPEAK, PartialExamType.ALL_PARTS),
        registration(2L, EFFECTIVE_FROM, "swe", "KESKI", ExamSessionType.READ_SPEAK, PartialExamType.ALL_PARTS),
        registration(3L, EFFECTIVE_FROM, "fin", "PERUS", ExamSessionType.READ_SPEAK, PartialExamType.READ)
      )
    );
    assertAmount(new BigDecimal("75"), amounts.get(1L));
    assertAmount(new BigDecimal("95.50"), amounts.get(2L));
    assertAmount(new BigDecimal("20"), amounts.get(3L));
  }

  @Test
  void testMissingScheduleOrLanguageLevelFailsExplicitly() {
    final var registration = fullRegistration(1L, EFFECTIVE_FROM, "swe", "KESKI");
    assertMissing(registration);
    createSchedule(EFFECTIVE_FROM);
    assertMissing(registration);
    assertMissing(fullRegistration(2L, EFFECTIVE_FROM, "fin", "OTHER"));
  }

  @Test
  void testMissingRateInNewScheduleDoesNotUseAnOlderRate() {
    createSchedule(EFFECTIVE_FROM);
    entityManager.persist(Factory.organizerCompensationSchedule(EFFECTIVE_FROM.plusMonths(6)));
    clear();
    assertMissing(fullRegistration(1L, EFFECTIVE_FROM.plusMonths(6), "fin", "KESKI"));
  }

  @Test
  void testFreeRegistrationsAndEmptyReportsNeedNoSchedule() {
    final var free = fullRegistration(1L, EFFECTIVE_FROM, "fin", "KESKI");
    when(free.getFreeRegistration()).thenReturn(true);
    assertEquals(Map.of(1L, BigDecimal.ZERO), organizerCompensationService.getCompensations(List.of(free)));
    assertEquals(Map.of(), organizerCompensationService.getCompensations(List.of()));
  }

  @ParameterizedTest
  @CsvSource({ "READ_SPEAK, LISTEN", "READ_SPEAK, WRITE", "LISTEN_WRITE, READ", "LISTEN_WRITE, SPEAK" })
  void testSubtestOutsideTheSessionsPoolHasNoCompensation(
    final ExamSessionType examSessionType,
    final PartialExamType partialExamType
  ) {
    createSchedule(EFFECTIVE_FROM);
    final var registration = registration(1L, EFFECTIVE_FROM, "fin", "KESKI", examSessionType, partialExamType);
    assertThrows(
      IllegalArgumentException.class,
      () -> organizerCompensationService.getCompensations(List.of(registration))
    );
  }

  private OrganizerCompensationSchedule createSchedule(final LocalDate effectiveFrom) {
    final var schedule = entityManager.persist(Factory.organizerCompensationSchedule(effectiveFrom));
    for (final String level : List.of("PERUS", "KESKI", "YLIN")) {
      entityManager.persist(Factory.organizerCompensationRate(schedule, "fin", level));
    }
    clear();
    return schedule;
  }

  private void clear() {
    entityManager.flush();
    entityManager.clear();
  }

  private void assertMissing(final PaymentReportProjection registration) {
    final var exception = assertThrows(
      APIException.class,
      () -> organizerCompensationService.getCompensations(List.of(registration))
    );
    assertEquals(APIExceptionType.PAYMENT_REPORT_COMPENSATION_MISSING, exception.getExceptionType());
  }

  private static void assertAmount(final BigDecimal expected, final BigDecimal actual) {
    assertEquals(0, expected.compareTo(actual));
  }

  private static PaymentReportProjection fullRegistration(
    final Long id,
    final LocalDate examDate,
    final String languageCode,
    final String levelCode
  ) {
    return registration(id, examDate, languageCode, levelCode, ExamSessionType.FULL, PartialExamType.ALL_PARTS);
  }

  private static PaymentReportProjection registration(
    final Long id,
    final LocalDate examDate,
    final String languageCode,
    final String levelCode,
    final ExamSessionType examSessionType,
    final PartialExamType partialExamType
  ) {
    final var registration = mock(PaymentReportProjection.class);
    when(registration.getRegistrationId()).thenReturn(id);
    when(registration.getExamDate()).thenReturn(examDate);
    when(registration.getLanguageCode()).thenReturn(languageCode);
    when(registration.getLevelCode()).thenReturn(levelCode);
    when(registration.getExamSessionType()).thenReturn(examSessionType.name());
    when(registration.getPartialExamType()).thenReturn(partialExamType.name());
    return registration;
  }
}
