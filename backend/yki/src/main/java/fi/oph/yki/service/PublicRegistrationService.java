package fi.oph.yki.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import fi.oph.yki.api.dto.PublicExamSessionContactDTO;
import fi.oph.yki.api.dto.PublicExamSessionDTO;
import fi.oph.yki.api.dto.PublicExamSessionLocationDTO;
import fi.oph.yki.api.dto.PublicOtherExamSessionRegistrationDTO;
import fi.oph.yki.api.dto.PublicRegistrationDetailsDTO;
import fi.oph.yki.api.dto.PublicRegistrationFormDTO;
import fi.oph.yki.api.dto.PublicRegistrationInitDTO;
import fi.oph.yki.api.dto.PublicRegistrationInitErrorDTO;
import fi.oph.yki.api.dto.PublicRegistrationInitResponseDTO;
import fi.oph.yki.api.dto.PublicRegistrationSubmitResponseDTO;
import fi.oph.yki.api.dto.PublicRegistrationUserDTO;
import fi.oph.yki.audit.AuditService;
import fi.oph.yki.audit.YkiOperation;
import fi.oph.yki.model.ExamDate;
import fi.oph.yki.model.ExamSession;
import fi.oph.yki.model.ExamSessionLocation;
import fi.oph.yki.model.Identity;
import fi.oph.yki.model.Person;
import fi.oph.yki.model.Registration;
import fi.oph.yki.model.RegistrationChangeEvent;
import fi.oph.yki.model.type.ExamSessionType;
import fi.oph.yki.model.type.IdentityAuthMethod;
import fi.oph.yki.model.type.PartialExamType;
import fi.oph.yki.model.type.RegistrationKind;
import fi.oph.yki.model.type.RegistrationState;
import fi.oph.yki.onr.OnrService;
import fi.oph.yki.repository.ConflictingRegistrationProjection;
import fi.oph.yki.repository.ExamSessionRepository;
import fi.oph.yki.repository.IdentityRepository;
import fi.oph.yki.repository.PersonRepository;
import fi.oph.yki.repository.RegistrationChangeEventRepository;
import fi.oph.yki.repository.RegistrationRepository;
import fi.oph.yki.solki.SolkiService;
import fi.oph.yki.util.exception.APIException;
import fi.oph.yki.util.exception.APIExceptionType;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@RequiredArgsConstructor
@Service
public class PublicRegistrationService {

  private static final Logger LOG = LoggerFactory.getLogger(PublicRegistrationService.class);

  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

  /**
   * As in legacy, a started registration is reserved for 30 minutes.
   */
  private static final Duration STARTED_REGISTRATION_DURATION = Duration.ofMinutes(30);

  private static final DateTimeFormatter PUBLISHED_AT_FORMATTER = DateTimeFormatter.ofPattern(
    "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"
  );

  private final RegistrationRepository registrationRepository;
  private final RegistrationChangeEventRepository registrationChangeEventRepository;
  private final ExamSessionRepository examSessionRepository;
  private final IdentityRepository identityRepository;
  private final PersonRepository personRepository;
  private final PaymentLinkService paymentLinkService;
  private final RegistrationLoginLinkService registrationLoginLinkService;
  private final RegistrationEmailService registrationEmailService;
  private final OnrService onrService;
  private final AuditService auditService;

  private static final Map<ExamSessionType, Set<PartialExamType>> ALLOWED_PARTIAL_EXAM_TYPES = Map.of(
    ExamSessionType.FULL,
    Set.of(PartialExamType.ALL_PARTS),
    ExamSessionType.READ_SPEAK,
    Set.of(PartialExamType.ALL_PARTS, PartialExamType.READ, PartialExamType.SPEAK),
    ExamSessionType.LISTEN_WRITE,
    Set.of(PartialExamType.ALL_PARTS, PartialExamType.LISTEN, PartialExamType.WRITE)
  );

  @Transactional
  public PublicRegistrationInitResponseDTO initRegistration(
    final Identity identity,
    final PublicRegistrationInitDTO initDTO
  ) {
    LOG.info("START: Init exam session {} registration", initDTO.examSessionId());

    final ExamSession examSession = examSessionRepository
      .findById(initDTO.examSessionId())
      .orElseThrow(() -> new APIException(APIExceptionType.NOT_FOUND));
    final PartialExamType partialExamType = initDTO.partialExamType();

    if (!isValidPartialExamType(examSession, partialExamType)) {
      throw new APIException(APIExceptionType.REGISTRATION_INVALID_PARTIAL_EXAM_TYPE);
    }

    final boolean toQueueRequested = Boolean.TRUE.equals(initDTO.toQueue());
    if (toQueueRequested && !isValidExamForQueue(examSession, partialExamType)) {
      throw new APIException(APIExceptionType.REGISTRATION_TO_QUEUE_NOT_ALLOWED);
    }

    if (!isRegistrationOpen(examSession)) {
      return buildErrorResponse(PublicRegistrationInitErrorDTO.builder().closed(true).build());
    }

    final Optional<ConflictingRegistrationProjection> conflicting = findConflictingRegistration(
      identity,
      examSession,
      partialExamType
    );
    if (conflicting.isPresent()) {
      final ConflictingRegistrationProjection other = conflicting.get();
      final PublicOtherExamSessionRegistrationDTO otherDTO = PublicOtherExamSessionRegistrationDTO
        .builder()
        .id(other.getExamSessionId())
        .registrationId(other.getId())
        .state(other.getState())
        .build();
      return buildErrorResponse(
        PublicRegistrationInitErrorDTO.builder().otherExamSessionRegistration(otherDTO).build()
      );
    }

    final boolean admissionAvailable =
      selectRegistrationKind(examSession, partialExamType) == RegistrationKind.ADMISSION;

    if (toQueueRequested && admissionAvailable) {
      throw new APIException(APIExceptionType.REGISTRATION_QUEUE_NOT_AVAILABLE);
    }

    if (!toQueueRequested && !admissionAvailable) {
      final boolean partialFull =
        !isValidExamForQueue(examSession, partialExamType) && anySubPartHasAdmission(examSession);
      return buildErrorResponse(
        PublicRegistrationInitErrorDTO.builder().full(true).toQueue(false).partialFull(partialFull).build()
      );
    }

    final Registration registration = createRegistration(
      initDTO.examSessionId(),
      identity,
      toQueueRequested ? RegistrationKind.QUEUE : RegistrationKind.ADMISSION,
      partialExamType
    );

    LOG.info("END: Init exam session {} registration success {}", initDTO.examSessionId(), registration.getId());
    return buildResponse(registration);
  }

  /**
   * As in legacy, a user can cancel only their own registration that has not been submitted.
   */
  @Transactional
  public void cancelRegistration(final Identity identity, final long examSessionId, final long registrationId) {
    final Registration registration = registrationRepository
      .findById(registrationId)
      .filter(r -> r.getExamSession().getId() == examSessionId)
      .orElseThrow(() -> new APIException(APIExceptionType.NOT_FOUND));

    if (registration.getIdentity() == null || registration.getIdentity().getId() != identity.getId()) {
      throw new APIException(APIExceptionType.REGISTRATION_NOT_OWNED);
    }

    if (registration.getState() != RegistrationState.STARTED) {
      throw new APIException(APIExceptionType.REGISTRATION_NOT_STARTED);
    }

    registration.setState(RegistrationState.CANCELLED);
    registrationRepository.save(registration);
    insertChangeEvent(registration, identity, "CANCEL");
    auditService.logPublicById(YkiOperation.CANCEL_REGISTRATION, Long.toString(registrationId));

    LOG.info("Registration {} cancelled", registrationId);
  }

  /**
   * Emails a link to the registration form, as an alternative to Suomi.fi identification. Opening
   * the link starts a session with the identity that started the registration.
   */
  @Transactional
  public void createLoginLink(
    final Identity identity,
    final long examSessionId,
    final long registrationId,
    final String email,
    final String lang
  ) {
    final Registration registration = registrationRepository
      .findById(registrationId)
      .filter(r -> r.getExamSession().getId() == examSessionId)
      .orElseThrow(() -> new APIException(APIExceptionType.NOT_FOUND));

    if (registration.getIdentity() == null || registration.getIdentity().getId() != identity.getId()) {
      throw new APIException(APIExceptionType.REGISTRATION_NOT_OWNED);
    }

    if (registration.getState() != RegistrationState.STARTED) {
      throw new APIException(APIExceptionType.REGISTRATION_NOT_STARTED);
    }

    if (!isRegistrationOpen(registration.getExamSession())) {
      throw new APIException(APIExceptionType.REGISTRATION_CLOSED);
    }

    if (registrationLoginLinkService.hasRecentLoginLink(registration, email)) {
      LOG.info("Not sending another login link for registration {} yet: recent link exists", registrationId);
      return;
    }

    final String code = registrationLoginLinkService.createLoginLink(registration, identity, email);
    registrationEmailService.sendLoginEmail(registration, email, code, lang);
    LOG.info("Login link created for registration {}", registrationId);
  }

  private Boolean isRegistrationOpen(final ExamSession examSession) {
    final LocalDate now = LocalDate.now();
    final LocalDate start = examSession.getExamDate().getRegistrationStartDate();
    final LocalDate end = examSession.getExamDate().getRegistrationEndDate();

    return start != null && end != null && now.isAfter(start) && now.isBefore(end);
  }

  private boolean isValidExamForQueue(final ExamSession examSession, final PartialExamType partialExamType) {
    return examSession.getType() == ExamSessionType.FULL || partialExamType != PartialExamType.ALL_PARTS;
  }

  private Boolean isValidPartialExamType(final ExamSession examSession, final PartialExamType partialExamType) {
    final Set<PartialExamType> allowed = ALLOWED_PARTIAL_EXAM_TYPES.get(examSession.getType());

    return allowed != null && allowed.contains(partialExamType);
  }

  private RegistrationKind selectRegistrationKind(
    final ExamSession examSession,
    final PartialExamType partialExamType
  ) {
    final long examSessionId = examSession.getId();

    if (examSession.getType() == ExamSessionType.FULL) {
      return isPoolFull(examSessionId, List.of(PartialExamType.ALL_PARTS.name()), examSession.getMaxParticipants())
        ? RegistrationKind.QUEUE
        : RegistrationKind.ADMISSION;
    }

    final PartialExamType rlSubType;
    final PartialExamType swSubType;
    if (examSession.getType() == ExamSessionType.READ_SPEAK) {
      rlSubType = PartialExamType.READ;
      swSubType = PartialExamType.SPEAK;
    } else {
      rlSubType = PartialExamType.LISTEN;
      swSubType = PartialExamType.WRITE;
    }

    if (partialExamType == rlSubType || partialExamType == PartialExamType.ALL_PARTS) {
      final List<String> rlTypes = List.of(PartialExamType.ALL_PARTS.name(), rlSubType.name());
      if (isPoolFull(examSessionId, rlTypes, examSession.getMaxParticipantsReadListen())) {
        return RegistrationKind.QUEUE;
      }
      if (partialExamType == rlSubType) {
        return RegistrationKind.ADMISSION;
      }
    }

    final List<String> swTypes = List.of(PartialExamType.ALL_PARTS.name(), swSubType.name());
    if (isPoolFull(examSessionId, swTypes, examSession.getMaxParticipantsSpeakWrite())) {
      return RegistrationKind.QUEUE;
    }

    return RegistrationKind.ADMISSION;
  }

  private boolean anySubPartHasAdmission(final ExamSession examSession) {
    final List<PartialExamType> subParts = examSession.getType() == ExamSessionType.READ_SPEAK
      ? List.of(PartialExamType.READ, PartialExamType.SPEAK)
      : List.of(PartialExamType.LISTEN, PartialExamType.WRITE);

    return subParts
      .stream()
      .anyMatch(subPart -> selectRegistrationKind(examSession, subPart) == RegistrationKind.ADMISSION);
  }

  private boolean isPoolFull(final long examSessionId, final List<String> partialExamTypes, final int maxParticipants) {
    final long queueCount = registrationRepository.countQueueRegistrations(examSessionId, partialExamTypes);
    if (queueCount > 0) {
      return true;
    }
    final long admissionCount = registrationRepository.countAdmissionRegistrations(examSessionId, partialExamTypes);

    return admissionCount >= maxParticipants;
  }

  private Optional<ConflictingRegistrationProjection> findConflictingRegistration(
    final Identity identity,
    final ExamSession examSession,
    final PartialExamType partialExamType
  ) {
    return registrationRepository.findConflictingRegistration(
      identity.getId(),
      examSession.getExamDate().getId(),
      examSession.getId(),
      partialExamType.name()
    );
  }

  private Registration createRegistration(
    final long examSessionId,
    final Identity identity,
    final RegistrationKind kind,
    final PartialExamType partialExamType
  ) {
    final ExamSession examSession = examSessionRepository.getReferenceById(examSessionId);
    final LocalDateTime now = LocalDateTime.now();

    final Registration registration = new Registration();
    registration.setExamSession(examSession);
    registration.setIdentity(identity);
    registration.setState(RegistrationState.STARTED);
    registration.setKind(kind);
    registration.setPartialExamType(partialExamType);
    registration.setCreatedAt(now);
    registration.setExpiresAt(now.plus(STARTED_REGISTRATION_DURATION));

    // TODO: handle PSQLException for max_participants exceeded (DB trigger)
    return registrationRepository.saveAndFlush(registration);
  }

  /**
   * Gets or creates a person. Returns OID the person.
   */
  private String getOrCreatePerson(
    final Identity identity,
    final long registrationId,
    final PublicRegistrationFormDTO formDTO
  ) {
    if (identity.getPerson() != null && identity.getPerson().getOid() != null) {
      return identity.getPerson().getOid();
    }
    final Optional<String> personOid;
    try {
      personOid = onrService.findOrCreatePerson(formDTO, registrationId);
    } catch (final Exception e) {
      LOG.error("Unable to find or create person in ONR for registration id {}", registrationId, e);
      throw new APIException(APIExceptionType.PERSON_CREATION_FAILED);
    }
    return personOid.orElseThrow(() -> new APIException(APIExceptionType.PERSON_CREATION_FAILED));
  }

  /**
   * As upsert-person! in legacy: the person's details are replaced with the ones from the form.
   */
  private Person savePerson(final String personOid, final PublicRegistrationFormDTO formDTO) {
    final Person person = personRepository
      .findById(personOid)
      .orElseGet(() -> {
        final Person newPerson = new Person();
        newPerson.setOid(personOid);
        return newPerson;
      });

    person.setFirstName(formDTO.firstName());
    person.setLastName(formDTO.lastName());
    person.setEmail(formDTO.email());
    person.setPhoneNumber(formDTO.phoneNumber());
    person.setSteetAddress(formDTO.streetAddress());
    person.setPostOffice(formDTO.postOffice());
    person.setZip(formDTO.zip());
    person.setNationalityCode(formDTO.nationalities().isEmpty() ? null : formDTO.nationalities().get(0));
    person.setGender(SolkiService.convertGender(formDTO.gender(), formDTO.ssn()));
    person.setCountryCode(formDTO.countryCode());
    person.setModifiedAt(LocalDateTime.now());

    return personRepository.saveAndFlush(person);
  }

  @Transactional
  public PublicRegistrationSubmitResponseDTO submitRegistration(
    final Identity identity,
    final long registrationId,
    final String lang,
    final PublicRegistrationFormDTO formDTO
  ) {
    LOG.info("START: Submitting registration id {}", registrationId);

    // Step 1: Load registration and verify it belongs to the identity and is in STARTED state
    final Registration registration = registrationRepository
      .findById(registrationId)
      .orElseThrow(() -> new APIException(APIExceptionType.NOT_FOUND));

    if (registration.getIdentity() == null || registration.getIdentity().getId() != identity.getId()) {
      throw new APIException(APIExceptionType.REGISTRATION_NOT_OWNED);
    }

    if (registration.getState() != RegistrationState.STARTED) {
      throw new APIException(APIExceptionType.REGISTRATION_NOT_STARTED);
    }

    // Step 3: Get or create person in ONR (oppijanumerorekisteri)
    // TODO: Should we call this inside a transaction,
    //  because we make (possibly multiple) HTTP request(s) inside this method?
    final String personOid = registration.getPerson() != null && StringUtils.hasText(registration.getPerson().getOid())
      ? registration.getPerson().getOid()
      : getOrCreatePerson(identity, registrationId, formDTO);

    final RegistrationState submittedState = resolveSubmittedState(registration, formDTO.freeRegistrationId());
    registration.setPerson(savePerson(personOid, formDTO));
    registration.setForm(buildFormJson(formDTO));
    registration.setState(submittedState);
    registration.setExpiresAt(null);
    registrationRepository.saveAndFlush(registration);

    // Step 6: Update registration details
    //   Set state, form, person_oid, expires_at
    // TODO: set registration fields and save
    //   (see: update-registration-details! in registration_db.clj)

    // Step 7: Create payment link or send free registration email
    //   ADMISSION + not free → create payment link and send payment email
    //   ADMISSION + free → send free registration confirmation email
    //   QUEUE → send enrolled-to-queue email
    String code = null;
    if (registration.getKind() == RegistrationKind.QUEUE) {
      registrationEmailService.sendEnrolledToQueueEmail(registration, lang);
    } else if (registration.getKind() == RegistrationKind.ADMISSION && submittedState == RegistrationState.COMPLETED) {
      registrationEmailService.sendFreeRegistrationEmail(registration, lang);
    } else if (registration.getKind() == RegistrationKind.ADMISSION && submittedState == RegistrationState.SUBMITTED) {
      registration.setExpiresAt(getPaymentExpiresAt(registration.getExamSession().getExamDate()));
      registrationRepository.saveAndFlush(registration);

      code = paymentLinkService.createPaymentLink(registration, identity);
      registrationEmailService.sendPaymentEmail(registration, code, lang);
    }

    // Step 8: Insert change event
    insertChangeEvent(registration, identity, "SUBMIT");

    LOG.info("END: Registration id {} submitted successfully", registrationId);

    return PublicRegistrationSubmitResponseDTO
      .builder()
      .success(true)
      .registrationKind(registration.getKind())
      .state(submittedState)
      .code(code)
      .build();
  }

  /**
   * As in legacy, the author is the person of the identity, and null for an identity without one.
   */
  private void insertChangeEvent(final Registration registration, final Identity identity, final String event) {
    final RegistrationChangeEvent changeEvent = new RegistrationChangeEvent();
    changeEvent.setEvent(event);
    changeEvent.setRegistrationId(registration.getId());
    changeEvent.setExamSessionId(registration.getExamSession().getId());
    changeEvent.setRegistrationState(registration.getState());
    changeEvent.setRegistrationKind(registration.getKind());
    if (registration.getOriginalExamSession() != null) {
      changeEvent.setOriginalExamSessionId(registration.getOriginalExamSession().getId());
    }
    changeEvent.setCreatedAt(LocalDateTime.now());
    changeEvent.setCreatedBy(identity.getPerson() != null ? identity.getPerson().getOid() : null);
    changeEvent.setAuthorType("USER");
    registrationChangeEventRepository.save(changeEvent);
  }

  /**
   * As in legacy: three whole days after today to pay, but no later than the end of the
   * registration period.
   */
  private static LocalDateTime getPaymentExpiresAt(final ExamDate examDate) {
    final LocalDateTime threeWholeDays = LocalDate.now().plusDays(4).atStartOfDay();
    final LocalDateTime registrationEnd = examDate.getRegistrationEndDate().plusDays(1).atStartOfDay();

    return threeWholeDays.isBefore(registrationEnd) ? threeWholeDays : registrationEnd;
  }

  private ObjectNode buildFormJson(final PublicRegistrationFormDTO form) {
    final ObjectNode node = OBJECT_MAPPER.createObjectNode();
    node.put("first_name", form.firstName());
    node.put("last_name", form.lastName());
    node.put("email", form.email());
    node.put("phone_number", form.phoneNumber());
    node.put("street_address", form.streetAddress());
    node.put("zip", form.zip());
    node.put("post_office", form.postOffice());
    node.put("certificate_lang", form.certificateLang());
    node.put("exam_lang", form.examLang());

    if (form.birthdate() != null) {
      node.put("birthdate", form.birthdate());
    }
    if (form.gender() != null) {
      node.put("gender", form.gender());
    }
    if (form.nationalityDesc() != null) {
      node.put("nationality_desc", form.nationalityDesc());
    }
    if (form.countryCode() != null) {
      node.put("country_code", form.countryCode());
    }
    if (form.nativeLanguage() != null) {
      node.put("native_language", form.nativeLanguage());
    }
    if (form.preferredName() != null) {
      node.put("preferred_name", form.preferredName());
    }
    if (form.nationalities() != null) {
      final ArrayNode arr = OBJECT_MAPPER.createArrayNode();
      form.nationalities().forEach(arr::add);
      node.set("nationalities", arr);
    }

    return node;
  }

  private RegistrationState resolveSubmittedState(final Registration registration, final Long freeRegistrationId) {
    if (registration.getKind() == RegistrationKind.QUEUE) {
      return RegistrationState.SUBMITTED;
    }

    // TODO: validate freeRegistrationId against DB free_registration record
    if (freeRegistrationId != null) {
      return RegistrationState.COMPLETED;
    }

    return RegistrationState.SUBMITTED;
  }

  @Transactional
  public void updateRegistrationPerson(final long registrationId, final Identity identity, final Person person) {
    final String personOid = person.getOid();

    final Registration registration = registrationRepository
      .findById(registrationId)
      .orElseThrow(() -> new APIException(APIExceptionType.NOT_FOUND));

    if (registration.getIdentity().getId() != identity.getId()) {
      throw new APIException(APIExceptionType.REGISTRATION_IDENTITY_MISMATCH);
    }

    if (!RegistrationState.STARTED.equals(registration.getState())) {
      throw new APIException(APIExceptionType.REGISTRATION_NOT_STARTED);
    }

    if (registration.getPerson() != null && !registration.getPerson().getOid().equals(personOid)) {
      throw new APIException(APIExceptionType.REGISTRATION_PERSON_MISMATCH);
    }

    identity.setPerson(person);
    identity.setAuthMethod(IdentityAuthMethod.SUOMI_FI);
    identity.setModifiedAt(LocalDateTime.now());
    identityRepository.save(identity);

    registration.setPerson(person);
    registration.setStrongAuth(true);
    registrationRepository.save(registration);
  }

  @Transactional(readOnly = true)
  public PublicRegistrationDetailsDTO getRegistrationDetails(final Identity identity, final long registrationId) {
    final Registration registration = registrationRepository
      .findById(registrationId)
      .orElseThrow(() -> new APIException(APIExceptionType.NOT_FOUND));

    if (registration.getIdentity() == null || registration.getIdentity().getId() != identity.getId()) {
      throw new APIException(APIExceptionType.REGISTRATION_NOT_OWNED);
    }

    return PublicRegistrationDetailsDTO
      .builder()
      .id(registration.getId())
      .kind(registration.getKind())
      .partialExamType(registration.getPartialExamType())
      .state(registration.getState())
      .examSession(buildExamSessionDTO(registration.getExamSession()))
      .user(buildUserDTO(registration.getIdentity().getPerson()))
      .email(registration.getForm() != null ? registration.getForm().path("email").asText(null) : null)
      .expiresIn(getExpiresInSeconds(registration.getExpiresAt()))
      .isStronglyIdentified(Boolean.TRUE.equals(registration.getStrongAuth()))
      .build();
  }

  /**
   * Seconds instead of a timestamp, so the frontend does not depend on the browser's time zone.
   * As in legacy, an expired registration has 0 seconds left.
   */
  private static Long getExpiresInSeconds(final LocalDateTime expiresAt) {
    if (expiresAt == null) {
      return null;
    }

    return Math.max(0, Duration.between(LocalDateTime.now(), expiresAt).toSeconds());
  }

  private static PublicRegistrationUserDTO buildUserDTO(final Person person) {
    if (person == null) {
      return null;
    }

    return PublicRegistrationUserDTO
      .builder()
      .oid(person.getOid())
      .firstName(person.getFirstName())
      .lastName(person.getLastName())
      .email(person.getEmail())
      .streetAddress(person.getSteetAddress())
      .postOffice(person.getPostOffice())
      .zip(person.getZip())
      .ssn("210281-9988") // TODO fix this
      .nationalities(person.getNationalityCode() != null ? List.of(person.getNationalityCode()) : List.of())
      .build();
  }

  private PublicExamSessionDTO buildExamSessionDTO(final ExamSession examSession) {
    final ExamDate examDate = examSession.getExamDate();
    final List<String> allPartialExamTypes = Arrays.stream(PartialExamType.values()).map(Enum::name).toList();
    final boolean isPartialSession = examSession.getType() != ExamSessionType.FULL;

    return PublicExamSessionDTO
      .builder()
      .id(examSession.getId())
      .languageCode(examSession.getLanguage())
      .levelCode(examSession.getLevel())
      .type(examSession.getType())
      .sessionDate(examDate.getExamDate())
      .registrationStartDate(examDate.getRegistrationStartDate())
      .registrationEndDate(examDate.getRegistrationEndDate())
      .startTimeReadListen(examSession.getStartTimeReadListen())
      .startTimeSpeakWrite(examSession.getStartTimeSpeakWrite())
      .maxParticipants(examSession.getMaxParticipants())
      .maxParticipantsReadListen(examSession.getMaxParticipantsReadListen())
      .maxParticipantsSpeakWrite(examSession.getMaxParticipantsSpeakWrite())
      .participants(registrationRepository.countAdmissionRegistrations(examSession.getId(), allPartialExamTypes))
      .participantsReadListen(isPartialSession ? countPoolParticipants(examSession, true) : 0)
      .participantsSpeakWrite(isPartialSession ? countPoolParticipants(examSession, false) : 0)
      .queue(registrationRepository.countQueueRegistrations(examSession.getId(), allPartialExamTypes))
      .publishedAt(formatPublishedAt(examSession.getPublishedAt()))
      .location(examSession.getLocations().stream().map(this::buildLocationDTO).toList())
      .examFee(null)
      .availableRegistrationKind(selectRegistrationKind(examSession, PartialExamType.ALL_PARTS))
      .partialRegistrationKind(buildPartialRegistrationKinds(examSession))
      .officeOid(examSession.getOfficeOid())
      .organizerOid(examSession.getOrganizer().getOid())
      .contact(buildContactDTOs(examSession))
      .open(isRegistrationOpen(examSession))
      .upcomingAdmission(isUpcomingAdmission(examDate))
      .build();
  }

  /**
   * Same format as {@code ExamSessionRepository}'s public exam session listing.
   */
  private static String formatPublishedAt(final LocalDateTime publishedAt) {
    if (publishedAt == null) {
      return null;
    }

    return publishedAt
      .atZone(ZoneId.systemDefault())
      .withZoneSameInstant(ZoneOffset.UTC)
      .format(PUBLISHED_AT_FORMATTER);
  }

  private long countPoolParticipants(final ExamSession examSession, final boolean readListen) {
    final PartialExamType subPart = examSession.getType() == ExamSessionType.READ_SPEAK
      ? (readListen ? PartialExamType.READ : PartialExamType.SPEAK)
      : (readListen ? PartialExamType.LISTEN : PartialExamType.WRITE);

    return registrationRepository.countAdmissionRegistrations(
      examSession.getId(),
      List.of(PartialExamType.ALL_PARTS.name(), subPart.name())
    );
  }

  private Map<PartialExamType, RegistrationKind> buildPartialRegistrationKinds(final ExamSession examSession) {
    final List<PartialExamType> partialExamTypes =
      switch (examSession.getType()) {
        case FULL -> List.of(PartialExamType.ALL_PARTS);
        case READ_SPEAK -> List.of(PartialExamType.ALL_PARTS, PartialExamType.READ, PartialExamType.SPEAK);
        case LISTEN_WRITE -> List.of(PartialExamType.ALL_PARTS, PartialExamType.LISTEN, PartialExamType.WRITE);
      };
    final Map<PartialExamType, RegistrationKind> kinds = new LinkedHashMap<>();
    partialExamTypes.forEach(pet -> kinds.put(pet, selectRegistrationKind(examSession, pet)));

    return kinds;
  }

  private PublicExamSessionLocationDTO buildLocationDTO(final ExamSessionLocation location) {
    return PublicExamSessionLocationDTO
      .builder()
      .name(location.getName())
      .streetAddress(location.getStreetAddress())
      .postOffice(location.getPostOffice())
      .zip(location.getZip())
      .otherLocationInfo(location.getOtherLocationInfo())
      .extraInformation(location.getExtraInformation())
      .lang(location.getLang())
      .build();
  }

  private List<PublicExamSessionContactDTO> buildContactDTOs(final ExamSession examSession) {
    if (
      examSession.getContactName() == null &&
      examSession.getContactEmail() == null &&
      examSession.getContactPhoneNumber() == null
    ) {
      return List.of();
    }

    return List.of(
      PublicExamSessionContactDTO
        .builder()
        .name(examSession.getContactName())
        .email(examSession.getContactEmail())
        .phoneNumber(examSession.getContactPhoneNumber())
        .build()
    );
  }

  private boolean isUpcomingAdmission(final ExamDate examDate) {
    final ZoneId helsinki = ZoneId.of("Europe/Helsinki");
    final ZonedDateTime admissionEnd = examDate.getRegistrationEndDate().atTime(16, 0).atZone(helsinki);

    return ZonedDateTime.now(helsinki).isBefore(admissionEnd);
  }

  private PublicRegistrationInitResponseDTO buildResponse(final Registration registration) {
    final ExamSession examSession = registration.getExamSession();

    return PublicRegistrationInitResponseDTO.builder().registrationId(registration.getId()).build();
  }

  private PublicRegistrationInitResponseDTO buildErrorResponse(final PublicRegistrationInitErrorDTO error) {
    return PublicRegistrationInitResponseDTO.builder().error(error).build();
  }

  @Transactional
  public void setRegistrationEmailAuthDetails(final Registration registration, final String email) {
    final ObjectNode form = registration.getForm() != null
      ? registration.getForm().deepCopy()
      : OBJECT_MAPPER.createObjectNode();
    form.put("email", email);

    registration.setForm(form);
    registration.setStrongAuth(false);
    registrationRepository.save(registration);
  }
}
