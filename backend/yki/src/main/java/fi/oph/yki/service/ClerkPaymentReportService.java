package fi.oph.yki.service;

import fi.oph.yki.api.dto.clerk.ClerkPaymentReportDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportOrganizerSummaryDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportRequestDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportRowDTO;
import fi.oph.yki.audit.AuditService;
import fi.oph.yki.audit.YkiOperation;
import fi.oph.yki.model.type.ExamSessionType;
import fi.oph.yki.model.type.PartialExamType;
import fi.oph.yki.model.type.RegistrationState;
import fi.oph.yki.repository.PaymentReportProjection;
import fi.oph.yki.repository.RegistrationRepository;
import fi.oph.yki.util.CodeNameMapper;
import fi.oph.yki.util.DateUtil;
import fi.vm.sade.auditlog.Target;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ClerkPaymentReportService {

  private static final Logger LOG = LoggerFactory.getLogger(ClerkPaymentReportService.class);

  private record PersonInExamSession(String personOid, Long examSessionId) {}

  private final RegistrationRepository registrationRepository;
  private final OrganizationService organizationService;
  private final OrganizerCompensationService organizerCompensationService;
  private final AuditService auditService;

  @Transactional(readOnly = true)
  public ClerkPaymentReportDTO getPaymentReport(final ClerkPaymentReportRequestDTO request) {
    final var target = new Target.Builder()
      .setField("from", request.from().toString())
      .setField("to", request.to().toString());
    if (request.organizers() != null && !request.organizers().isEmpty()) {
      target.setField("organizers", String.join(",", request.organizers()));
    }
    auditService.logClerkWithTarget(YkiOperation.DOWNLOAD_PAYMENT_REPORT, target.build());
    return getPaymentReport(request, null);
  }

  @Transactional(readOnly = true)
  public ClerkPaymentReportDTO getPaymentReport(final ClerkPaymentReportRequestDTO request, final Long examSessionId) {
    final long startedAt = System.nanoTime();
    LOG.info("Loading payment report from {} to {}", request.from(), request.to());
    final String[] organizers = request.organizers() == null || request.organizers().isEmpty()
      ? null
      : request.organizers().toArray(String[]::new);

    final List<PaymentReportProjection> rows = registrationRepository.findPaymentReportRows(
      request.from(),
      request.to(),
      organizers,
      examSessionId
    );
    LOG.info(
      "Loaded {} payment report source rows in {}s",
      rows.size(),
      TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt) / 1000.0
    );
    final Map<Long, BigDecimal> compensations = organizerCompensationService.getCompensations(
      distinctRegistrations(rows)
    );

    final Map<String, String> organizerNames = organizationService.getOrganizationNames(
      rows.stream().map(PaymentReportProjection::getOrganizerOid).distinct().toList()
    );

    final Map<PersonInExamSession, List<PaymentReportProjection>> rowsByPersonInExamSession = rows
      .stream()
      .collect(
        Collectors.groupingBy(
          row -> new PersonInExamSession(row.getPersonOid(), row.getExamSessionId()),
          LinkedHashMap::new,
          Collectors.toList()
        )
      );

    final List<ClerkPaymentReportRowDTO> reportRows = rowsByPersonInExamSession
      .values()
      .stream()
      .map(personRows -> toRowDTO(personRows, organizerNames, compensations))
      .sorted(
        Comparator
          .comparing(ClerkPaymentReportRowDTO::organizer, Comparator.nullsLast(String::compareToIgnoreCase))
          .thenComparing(ClerkPaymentReportRowDTO::examDate, Comparator.nullsLast(Comparator.naturalOrder()))
          .thenComparing(ClerkPaymentReportRowDTO::lastName, Comparator.nullsLast(String::compareToIgnoreCase))
          .thenComparing(ClerkPaymentReportRowDTO::firstName, Comparator.nullsLast(String::compareToIgnoreCase))
      )
      .toList();

    final ClerkPaymentReportDTO report = ClerkPaymentReportDTO
      .builder()
      .rows(reportRows)
      .organizerSummaries(toOrganizerSummaries(rows, organizerNames, compensations))
      .build();
    LOG.info(
      "Prepared {} payment report rows in {}s",
      reportRows.size(),
      TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt) / 1000.0
    );
    return report;
  }

  private ClerkPaymentReportRowDTO toRowDTO(
    final List<PaymentReportProjection> personRows,
    final Map<String, String> organizerNames,
    final Map<Long, BigDecimal> compensations
  ) {
    final PaymentReportProjection row = personRows.get(0);
    final Collection<PaymentReportProjection> registrations = distinctRegistrations(personRows);
    final Set<PartialExamType> subtests = registrations
      .stream()
      .flatMap(registration -> subtests(registration).stream())
      .collect(Collectors.toSet());

    return ClerkPaymentReportRowDTO
      .builder()
      .organizer(organizerNames.getOrDefault(row.getOrganizerOid(), row.getOrganizerOid()))
      .lastName(row.getLastName())
      .firstName(row.getFirstName())
      .email(row.getEmail())
      .registrationStates(
        registrations
          .stream()
          .map(registration -> RegistrationState.valueOf(registration.getRegistrationState()))
          .toList()
      )
      .paidAt(
        joinValues(personRows.stream().map(PaymentReportProjection::getPaidAt).map(DateUtil::formatOptionalDateTime))
      )
      .examDate(row.getExamDate())
      .originalExamDate(
        personRows
          .stream()
          .map(PaymentReportProjection::getOriginalExamDate)
          .filter(Objects::nonNull)
          .findFirst()
          .orElse(null)
      )
      .examLanguage(CodeNameMapper.languageName(row.getLanguageCode()))
      .examLevel(CodeNameMapper.levelName(row.getLevelCode()))
      .partialExamRead(subtests.contains(PartialExamType.READ) ? 1 : 0)
      .partialExamListen(subtests.contains(PartialExamType.LISTEN) ? 1 : 0)
      .partialExamSpeak(subtests.contains(PartialExamType.SPEAK) ? 1 : 0)
      .partialExamWrite(subtests.contains(PartialExamType.WRITE) ? 1 : 0)
      .reference(joinValues(personRows.stream().map(PaymentReportProjection::getReference)))
      .organizerCompensation(organizerCompensation(registrations, compensations))
      .frSource(
        joinValues(
          registrations
            .stream()
            .map(PaymentReportProjection::getFrSource)
            .map(ClerkPaymentReportService::formatFrSource)
            .distinct()
        )
      )
      .frIsForeign(anyTrue(registrations.stream().map(PaymentReportProjection::getFrIsForeign)))
      .frMatriculationExam(anyTrue(registrations.stream().map(PaymentReportProjection::getFrMatriculationExam)))
      .frEb(anyTrue(registrations.stream().map(PaymentReportProjection::getFrEb)))
      .frDia(anyTrue(registrations.stream().map(PaymentReportProjection::getFrDia)))
      .frHigherEducationConcluded(
        anyTrue(registrations.stream().map(PaymentReportProjection::getFrHigherEducationConcluded))
      )
      .frHigherEducationEnrolled(
        anyTrue(registrations.stream().map(PaymentReportProjection::getFrHigherEducationEnrolled))
      )
      .build();
  }

  private List<ClerkPaymentReportOrganizerSummaryDTO> toOrganizerSummaries(
    final List<PaymentReportProjection> rows,
    final Map<String, String> organizerNames,
    final Map<Long, BigDecimal> compensations
  ) {
    final Map<String, List<PaymentReportProjection>> registrationsByOrganizer = distinctRegistrations(rows)
      .stream()
      .collect(Collectors.groupingBy(PaymentReportProjection::getOrganizerOid));

    return registrationsByOrganizer
      .entrySet()
      .stream()
      .map(entry ->
        ClerkPaymentReportOrganizerSummaryDTO
          .builder()
          .organizer(organizerNames.getOrDefault(entry.getKey(), entry.getKey()))
          .registrationCount(entry.getValue().size())
          .organizerCompensation(organizerCompensation(entry.getValue(), compensations))
          .build()
      )
      .sorted(
        Comparator.comparing(
          ClerkPaymentReportOrganizerSummaryDTO::organizer,
          Comparator.nullsLast(String::compareToIgnoreCase)
        )
      )
      .toList();
  }

  // A registration with several paid payments has several rows, but it is compensated once.
  private static Collection<PaymentReportProjection> distinctRegistrations(final List<PaymentReportProjection> rows) {
    return rows
      .stream()
      .collect(
        Collectors.toMap(
          PaymentReportProjection::getRegistrationId,
          Function.identity(),
          (first, second) -> first,
          LinkedHashMap::new
        )
      )
      .values();
  }

  private BigDecimal organizerCompensation(
    final Collection<PaymentReportProjection> registrations,
    final Map<Long, BigDecimal> compensations
  ) {
    return registrations
      .stream()
      .map(registration -> compensations.get(registration.getRegistrationId()))
      .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  private static Set<PartialExamType> subtests(final PaymentReportProjection registration) {
    final PartialExamType partialExamType = PartialExamType.valueOf(registration.getPartialExamType());

    return switch (ExamSessionType.valueOf(registration.getExamSessionType())) {
      case FULL -> EnumSet.of(
        PartialExamType.READ,
        PartialExamType.LISTEN,
        PartialExamType.SPEAK,
        PartialExamType.WRITE
      );
      case READ_SPEAK -> partialExamType == PartialExamType.ALL_PARTS
        ? EnumSet.of(PartialExamType.READ, PartialExamType.SPEAK)
        : EnumSet.of(partialExamType);
      case LISTEN_WRITE -> partialExamType == PartialExamType.ALL_PARTS
        ? EnumSet.of(PartialExamType.LISTEN, PartialExamType.WRITE)
        : EnumSet.of(partialExamType);
    };
  }

  private static String formatFrSource(final String source) {
    return "USER".equals(source) ? "Asiakas" : source;
  }

  private static Boolean anyTrue(final Stream<Boolean> values) {
    return values.filter(Objects::nonNull).reduce((first, second) -> first || second).orElse(null);
  }

  private static String joinValues(final Stream<String> values) {
    final List<String> present = values.filter(Objects::nonNull).toList();
    return present.isEmpty() ? null : String.join(", ", present);
  }
}
