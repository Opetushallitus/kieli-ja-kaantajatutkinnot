package fi.oph.yki.service;

import fi.oph.yki.api.dto.clerk.ClerkExamSessionCreateDTO;
import fi.oph.yki.api.dto.clerk.ClerkExamSessionDTO;
import fi.oph.yki.api.dto.clerk.ClerkExamSessionLocationDTO;
import fi.oph.yki.api.dto.clerk.ClerkExamSessionSummaryDTO;
import fi.oph.yki.api.dto.clerk.ClerkExamSessionUpdateDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportRequestDTO;
import fi.oph.yki.api.dto.clerk.ClerkRegistrationDTO;
import fi.oph.yki.audit.AuditService;
import fi.oph.yki.audit.YkiOperation;
import fi.oph.yki.audit.dto.ClerkExamSessionAuditDTO;
import fi.oph.yki.model.ExamDate;
import fi.oph.yki.model.ExamSession;
import fi.oph.yki.model.ExamSessionLocation;
import fi.oph.yki.model.Organizer;
import fi.oph.yki.model.Registration;
import fi.oph.yki.model.type.ExamSessionType;
import fi.oph.yki.model.type.PartialExamType;
import fi.oph.yki.model.type.RegistrationState;
import fi.oph.yki.onr.OnrService;
import fi.oph.yki.onr.dto.PersonalDataDTO;
import fi.oph.yki.repository.ExamDateRepository;
import fi.oph.yki.repository.ExamSessionRepository;
import fi.oph.yki.repository.OrganizerRepository;
import fi.oph.yki.repository.RegistrationRepository;
import fi.oph.yki.repository.RegistrationWithQueuePositionProjection;
import fi.oph.yki.util.RegistrationUtil;
import fi.oph.yki.util.exception.APIException;
import fi.oph.yki.util.exception.APIExceptionType;
import fi.oph.yki.view.ExamSessionXlsxDataRowUtil;
import fi.oph.yki.view.ExamSessionXlsxView;
import fi.oph.yki.view.PaymentReportXlsxView;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.view.document.AbstractXlsxView;

@RequiredArgsConstructor
@Service
public class ClerkExamSessionService {

  private final ExamSessionRepository examSessionRepository;
  private final RegistrationRepository registrationRepository;
  private final ExamDateRepository examDateRepository;
  private final OrganizerRepository organizerRepository;
  private final AuditService auditService;
  private final OnrService onrService;
  private final ClerkPaymentReportService clerkPaymentReportService;
  private static final Logger LOG = LoggerFactory.getLogger(ClerkExamSessionService.class);

  // The clerk UI sends the value of <input type="time">, which is always HH:mm
  private static final DateTimeFormatter START_TIME_FORMAT = DateTimeFormatter
    .ofPattern("HH:mm")
    .withResolverStyle(ResolverStyle.STRICT);

  // Allowed start times of the partial exams, both ends included.
  private static final LocalTime READ_LISTEN_MORNING_FROM = LocalTime.of(8, 0);
  private static final LocalTime READ_LISTEN_MORNING_TO = LocalTime.of(13, 0);
  private static final LocalTime READ_LISTEN_EVENING_FROM = LocalTime.of(15, 0);
  private static final LocalTime READ_LISTEN_EVENING_TO = LocalTime.of(18, 0);
  private static final LocalTime SPEAK_WRITE_FROM = LocalTime.of(14, 0);
  private static final LocalTime SPEAK_WRITE_TO = LocalTime.of(16, 0);

  private void assertOrganizerAccess(final String oid, final Long examSessionId) {
    final Organizer organizer = organizerRepository.findByOidAndDeletedAtIsNull(oid).orElseThrow();
    final ExamSession examSession = examSessionRepository.getReferenceById(examSessionId);

    if (examSession.getOrganizer().getId() != organizer.getId()) {
      throw new AccessDeniedException(
        String.format("Exam session (%s) not related to organizer (%s)", examSessionId, oid)
      );
    }
  }

  private static void assertStartTimesAllowed(
    final ExamSessionType type,
    final String startTimeReadListen,
    final String startTimeSpeakWrite
  ) {
    if (type != ExamSessionType.READ_SPEAK && type != ExamSessionType.LISTEN_WRITE) {
      return;
    }

    final LocalTime readListen = parseStartTime(startTimeReadListen);
    final LocalTime speakWrite = parseStartTime(startTimeSpeakWrite);
    final boolean isReadListenAllowed =
      isWithin(readListen, READ_LISTEN_MORNING_FROM, READ_LISTEN_MORNING_TO) ||
      isWithin(readListen, READ_LISTEN_EVENING_FROM, READ_LISTEN_EVENING_TO);
    final boolean isSpeakWriteAllowed = isWithin(speakWrite, SPEAK_WRITE_FROM, SPEAK_WRITE_TO);

    if (!isReadListenAllowed || !isSpeakWriteAllowed) {
      throw new APIException(APIExceptionType.EXAM_SESSION_START_TIME_NOT_ALLOWED);
    }
  }

  private static LocalTime parseStartTime(final String startTime) {
    if (startTime == null) {
      throw new APIException(APIExceptionType.EXAM_SESSION_START_TIME_NOT_ALLOWED);
    }
    try {
      return LocalTime.parse(startTime, START_TIME_FORMAT);
    } catch (final DateTimeParseException e) {
      throw new APIException(APIExceptionType.EXAM_SESSION_START_TIME_NOT_ALLOWED);
    }
  }

  private static boolean isWithin(final LocalTime time, final LocalTime from, final LocalTime to) {
    return !time.isBefore(from) && !time.isAfter(to);
  }

  @Transactional(readOnly = true)
  public ClerkExamSessionDTO getExamSession(final String oid, final Long examSessionId) {
    assertOrganizerAccess(oid, examSessionId);

    return getExamSession(examSessionId);
  }

  @Transactional(readOnly = true)
  public ClerkExamSessionDTO getExamSession(final Long examSessionId) {
    auditService.logById(YkiOperation.GET_EXAM_SESSION, examSessionId);

    final ExamSession examSession = examSessionRepository.getReferenceById(examSessionId);

    return toDTO(examSession);
  }

  @Transactional(readOnly = true)
  public List<ClerkExamSessionDTO> getExamSessionsByLanguageAndLevel(final String language, final String level) {
    auditService.logOperation(YkiOperation.LIST_EXAM_SESSIONS);
    return examSessionRepository
      .getByLanguageAndLevelOrderByExamDateExamDateDesc(language, level)
      .stream()
      .map(this::toDTO)
      .toList();
  }

  @Transactional(readOnly = true)
  public List<ClerkExamSessionSummaryDTO> getExamSessionSummariesByLanguageAndLevel(
    final String language,
    final String level
  ) {
    auditService.logOperation(YkiOperation.LIST_EXAM_SESSIONS);
    return examSessionRepository
      .findByLanguageAndLevelWithDateAndLocations(language, level)
      .stream()
      .map(ClerkExamSessionService::toSummaryDTO)
      .toList();
  }

  private static ClerkExamSessionSummaryDTO toSummaryDTO(final ExamSession session) {
    return new ClerkExamSessionSummaryDTO(
      session.getId(),
      session.getExamDate().getExamDate(),
      session.getLanguage(),
      session.getLevel(),
      session.getLocations().stream().map(RegistrationUtil::createClerkExamSessionLocationDTO).toList()
    );
  }

  private static final List<RegistrationState> VISIBLE_STATES = List.of(
    RegistrationState.COMPLETED,
    RegistrationState.SUBMITTED,
    RegistrationState.CANCELLED,
    RegistrationState.PAID_AND_CANCELLED,
    RegistrationState.EXPIRED
  );

  private Map<String, String> getOidToSsnMap(final List<Registration> registrations) {
    final List<String> oids = registrations
      .stream()
      .map(r -> r.getPerson() != null ? r.getPerson().getOid() : null)
      .filter(oid -> oid != null)
      .distinct()
      .toList();

    if (oids.isEmpty()) {
      return Map.of();
    }

    try {
      return onrService
        .listPersonDetails(oids)
        .stream()
        .filter(dto -> dto.getIdentityNumber() != null)
        .collect(Collectors.toMap(PersonalDataDTO::getOidHenkilo, PersonalDataDTO::getIdentityNumber));
    } catch (final Exception e) {
      LOG.error("Unable to get identity numbers from ONR", e);
      return Map.of();
    }
  }

  private Map<Long, Long> getQueuePositions(final ExamSession examSession) {
    final Map<Long, Long> queuePositions;
    if (ExamSessionType.FULL.equals(examSession.getType())) {
      queuePositions =
        registrationRepository
          .getQueuePositionsByExamSession(examSession.getId(), PartialExamType.ALL_PARTS.toString())
          .stream()
          .collect(
            Collectors.toMap(
              RegistrationWithQueuePositionProjection::getId,
              RegistrationWithQueuePositionProjection::getQueuePosition
            )
          );
    } else {
      queuePositions = new HashMap<>();
      final PartialExamType partialType1;
      final PartialExamType partialType2;
      if (ExamSessionType.READ_SPEAK.equals(examSession.getType())) {
        partialType1 = PartialExamType.READ;
        partialType2 = PartialExamType.SPEAK;
      } else {
        partialType1 = PartialExamType.LISTEN;
        partialType2 = PartialExamType.WRITE;
      }

      final Map<Long, Long> queuePositions1 = registrationRepository
        .getQueuePositionsByExamSession(examSession.getId(), partialType1.toString())
        .stream()
        .collect(
          Collectors.toMap(
            RegistrationWithQueuePositionProjection::getId,
            RegistrationWithQueuePositionProjection::getQueuePosition
          )
        );
      final Map<Long, Long> queuePositions2 = registrationRepository
        .getQueuePositionsByExamSession(examSession.getId(), partialType2.toString())
        .stream()
        .collect(
          Collectors.toMap(
            RegistrationWithQueuePositionProjection::getId,
            RegistrationWithQueuePositionProjection::getQueuePosition
          )
        );
      queuePositions.putAll(queuePositions1);
      queuePositions.putAll(queuePositions2);
    }

    return queuePositions;
  }

  private ClerkExamSessionDTO toDTO(final ExamSession examSession) {
    final var registrations = registrationRepository.getByExamSessionAndStateInAndFormIsNotNull(
      examSession,
      VISIBLE_STATES
    );

    final Map<Long, Long> queuePositions = getQueuePositions(examSession);

    final Map<String, String> oidToSsn = getOidToSsnMap(registrations);

    final List<ClerkRegistrationDTO> registrationDTOs = registrations
      .stream()
      .map(r -> RegistrationUtil.createClerkRegistrationDTO(r, queuePositions.get(r.getId()), oidToSsn))
      .toList();
    final List<ClerkExamSessionLocationDTO> locationDTOS = examSession
      .getLocations()
      .stream()
      .map(RegistrationUtil::createClerkExamSessionLocationDTO)
      .toList();
    final ExamDate examDate = examSession.getExamDate();
    final var activeRegistrations = registrationDTOs
      .stream()
      .filter(r -> r.state() == RegistrationState.COMPLETED || r.state() == RegistrationState.SUBMITTED)
      .toList();
    final int participants = activeRegistrations.size();
    final int participantsReadListen = (int) activeRegistrations
      .stream()
      .filter(r ->
        r.partialExamType() == PartialExamType.READ ||
        r.partialExamType() == PartialExamType.LISTEN ||
        r.partialExamType() == PartialExamType.ALL_PARTS
      )
      .count();
    final int participantsSpeakWrite = (int) activeRegistrations
      .stream()
      .filter(r ->
        r.partialExamType() == PartialExamType.SPEAK ||
        r.partialExamType() == PartialExamType.WRITE ||
        r.partialExamType() == PartialExamType.ALL_PARTS
      )
      .count();

    return ClerkExamSessionDTO
      .builder()
      .id(examSession.getId())
      .participants(participants)
      .participantsReadListen(participantsReadListen)
      .participantsSpeakWrite(participantsSpeakWrite)
      .level(examSession.getLevel())
      .language(examSession.getLanguage())
      .type(examSession.getType())
      .location(locationDTOS)
      .registrations(registrationDTOs)
      .date(examDate.getExamDate())
      .registrationStartDate(examDate.getRegistrationStartDate())
      .registrationEndDate(examDate.getRegistrationEndDate())
      .maxParticipantsTotal(examSession.getMaxParticipants())
      .maxParticipantsReadListen(examSession.getMaxParticipantsReadListen())
      .maxParticipantsSpeakWrite(examSession.getMaxParticipantsSpeakWrite())
      .startTimeReadListen(examSession.getStartTimeReadListen())
      .startTimeSpeakWrite(examSession.getStartTimeSpeakWrite())
      .contactName(examSession.getContactName())
      .contactEmail(examSession.getContactEmail())
      .contactPhoneNumber(examSession.getContactPhoneNumber())
      .build();
  }

  @Transactional(readOnly = true)
  public AbstractXlsxView getPaymentReportExcel(final String oid, final long examSessionId) {
    assertOrganizerAccess(oid, examSessionId);
    auditService.logById(YkiOperation.DOWNLOAD_EXAM_SESSION_PAYMENT_REPORT, examSessionId);
    final var examSession = examSessionRepository.getReferenceById(examSessionId);
    final var examDate = examSession.getExamDate().getExamDate();
    final var report = clerkPaymentReportService.getPaymentReport(
      ClerkPaymentReportRequestDTO.builder().from(examDate).to(examDate).organizers(List.of(oid)).build(),
      examSessionId
    );
    return new PaymentReportXlsxView(report, examDate, examDate, false);
  }

  @Transactional(readOnly = true)
  public AbstractXlsxView getExamSessionExcel(final String oid, final long examSessionId) {
    assertOrganizerAccess(oid, examSessionId);

    return getExamSessionExcel(examSessionId);
  }

  @Transactional(readOnly = true)
  public AbstractXlsxView getExamSessionExcel(final long examSessionId) {
    auditService.logById(YkiOperation.DOWNLOAD_EXAM_SESSION_EXCEL, examSessionId);

    final var examSession = examSessionRepository.getReferenceById(examSessionId);
    final var registrations = registrationRepository.getByExamSessionAndStateInAndFormIsNotNull(
      examSession,
      VISIBLE_STATES
    );
    final Map<String, String> oidToSsn = getOidToSsnMap(registrations);
    final var excelData = ExamSessionXlsxDataRowUtil.createExcelData(
      examSession,
      registrations,
      oidToSsn,
      getQueuePositions(examSession)
    );

    return new ExamSessionXlsxView(excelData);
  }

  @Transactional
  public ClerkExamSessionDTO updateExamSession(
    final String oid,
    final long examSessionId,
    final ClerkExamSessionUpdateDTO dto
  ) {
    final Organizer organizer = organizerRepository.findByOidAndDeletedAtIsNull(oid).orElseThrow();
    final ExamSession examSession = examSessionRepository.getReferenceById(examSessionId);

    if (examSession.getOrganizer().getId() != organizer.getId()) {
      throw new AccessDeniedException(
        String.format("Exam session (%s) not related to organizer (%s)", examSessionId, oid)
      );
    }

    return updateExamSession(examSessionId, dto);
  }

  @Transactional
  public ClerkExamSessionDTO updateExamSession(final long examSessionId, final ClerkExamSessionUpdateDTO dto) {
    final ExamSession examSession = examSessionRepository.getReferenceById(examSessionId);
    assertStartTimesAllowed(examSession.getType(), dto.startTimeReadListen(), dto.startTimeSpeakWrite());
    final ClerkExamSessionDTO beforeDTO = toDTO(examSession);

    if (dto.language() != null) {
      examSession.setLanguage(dto.language());
    }
    if (dto.level() != null) {
      examSession.setLevel(dto.level());
    }

    if (examSession.getType().equals(ExamSessionType.FULL)) {
      examSession.setMaxParticipants(dto.maxParticipantsTotal());
    } else {
      examSession.setMaxParticipants(dto.maxParticipantsReadListen() + dto.maxParticipantsSpeakWrite());
      examSession.setMaxParticipantsSpeakWrite(dto.maxParticipantsSpeakWrite());
      examSession.setMaxParticipantsReadListen(dto.maxParticipantsReadListen());
    }
    examSession.setStartTimeReadListen(dto.startTimeReadListen());
    examSession.setStartTimeSpeakWrite(dto.startTimeSpeakWrite());

    if (dto.location() != null && !dto.location().isEmpty()) {
      examSession
        .getLocations()
        .forEach(loc -> {
          final var locDto = dto.location().stream().filter(l -> l.lang().equals(loc.getLang())).findFirst();

          if (locDto.isPresent()) {
            loc.setLang(locDto.get().lang());
            loc.setStreetAddress(locDto.get().streetAddress());
            loc.setZip(locDto.get().postalCode());
            loc.setPostOffice(locDto.get().city());
            loc.setOtherLocationInfo(locDto.get().otherLocationInfo());
            loc.setExtraInformation(locDto.get().extraInformation());
          }
        });
    }

    examSession.setContactName(dto.contactName());
    examSession.setContactEmail(dto.contactEmail());
    examSession.setContactPhoneNumber(dto.contactPhoneNumber());

    final ClerkExamSessionDTO afterDTO = toDTO(examSession);
    auditService.logUpdate(
      YkiOperation.UPDATE_EXAM_SESSION,
      examSessionId,
      new ClerkExamSessionAuditDTO(beforeDTO),
      new ClerkExamSessionAuditDTO(afterDTO)
    );

    return afterDTO;
  }

  @Transactional
  public ClerkExamSessionDTO createExamSession(final ClerkExamSessionCreateDTO dto) {
    assertStartTimesAllowed(dto.type(), dto.startTimeReadListen(), dto.startTimeSpeakWrite());

    final ExamDate examDate = examDateRepository.getReferenceById(dto.examDateId());
    final Organizer organizer = organizerRepository
      .findByOidAndDeletedAtIsNull(dto.organizerOid())
      .orElseThrow(() -> new IllegalArgumentException("Organizer not found for oid: " + dto.organizerOid()));

    final ExamSession examSession = new ExamSession();
    examSession.setExamDate(examDate);
    examSession.setOrganizer(organizer);
    examSession.setOfficeOid(dto.officeOid());
    examSession.setLanguage(dto.language());
    examSession.setLevel(dto.level());
    examSession.setType(dto.type());
    if (dto.type().equals(ExamSessionType.FULL)) {
      examSession.setMaxParticipants(dto.maxParticipantsTotal());
    } else {
      examSession.setMaxParticipants(dto.maxParticipantsSpeakWrite() + dto.maxParticipantsReadListen());
      examSession.setMaxParticipantsSpeakWrite(dto.maxParticipantsSpeakWrite());
      examSession.setMaxParticipantsReadListen(dto.maxParticipantsReadListen());
    }
    examSession.setStartTimeReadListen(dto.startTimeReadListen());
    examSession.setStartTimeSpeakWrite(dto.startTimeSpeakWrite());
    examSession.setContactName(dto.contactName());
    examSession.setContactEmail(dto.contactEmail());
    examSession.setContactPhoneNumber(dto.contactPhoneNumber());

    if (dto.location() != null) {
      for (final var locDto : dto.location()) {
        final ExamSessionLocation location = new ExamSessionLocation();
        location.setExamSession(examSession);
        location.setLang(locDto.lang() != null ? locDto.lang() : "fi");
        location.setStreetAddress(locDto.streetAddress());
        location.setZip(locDto.postalCode());
        location.setPostOffice(locDto.city());
        location.setName(locDto.name());
        location.setOtherLocationInfo(locDto.otherLocationInfo());
        location.setExtraInformation(locDto.extraInformation());
        examSession.getLocations().add(location);
      }
    }

    final ExamSession saved = examSessionRepository.save(examSession);
    final ClerkExamSessionDTO savedDto = toDTO(saved);
    auditService.logCreate(YkiOperation.CREATE_EXAM_SESSION, saved.getId(), new ClerkExamSessionAuditDTO(savedDto));

    return savedDto;
  }
}
