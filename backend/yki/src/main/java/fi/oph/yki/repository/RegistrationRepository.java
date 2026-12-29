package fi.oph.yki.repository;

import fi.oph.yki.model.ExamSession;
import fi.oph.yki.model.Registration;
import fi.oph.yki.model.type.PartialExamType;
import fi.oph.yki.model.type.RegistrationKind;
import fi.oph.yki.model.type.RegistrationState;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public interface RegistrationRepository extends JpaRepository<Registration, Long>, RegistrationQueueLiftRepository {
  List<Registration> getByPersonOid(String personOid);
  Optional<Registration> getByIdAndPersonOidAndStateAndKind(
    Long id,
    String personOid,
    RegistrationState state,
    RegistrationKind kind
  );
  List<Registration> getByExamSessionAndStateInAndFormIsNotNull(
    ExamSession examSession,
    List<RegistrationState> states
  );

  @Query(
    "SELECT r FROM Registration r LEFT JOIN FETCH r.person" +
    " WHERE r.examSession = :examSession AND r.state = :state" +
    " ORDER BY r.id ASC"
  )
  List<Registration> getByExamSessionAndState(
    @Param("examSession") ExamSession examSession,
    @Param("state") RegistrationState state
  );

  @Query(
    value = """
      SELECT r.id AS id,
          ROW_NUMBER() OVER (
            ORDER BY r.created
          ) AS queuePosition
      FROM registration r
      WHERE r.exam_session_id = :examSessionId
        AND (r.state = 'SUBMITTED' OR r.state = 'STARTED')
        AND r.kind = 'QUEUE'
        AND r.partial_exam_type::text = :partialExamType
      ORDER BY r.created
    """,
    nativeQuery = true
  )
  List<RegistrationWithQueuePositionProjection> getQueuePositionsByExamSession(
    @Param("examSessionId") long examSessionId,
    @Param("partialExamType") String partialExamType
  );

  @Query(
    value = """
      SELECT COUNT(*)
      FROM registration r
      WHERE r.exam_session_id = :examSessionId
        AND r.kind::text = 'QUEUE'
        AND r.state::text IN ('STARTED', 'SUBMITTED')
        AND r.partial_exam_type::text IN (:partialExamTypes)
    """,
    nativeQuery = true
  )
  long countQueueRegistrations(
    @Param("examSessionId") long examSessionId,
    @Param("partialExamTypes") List<String> partialExamTypes
  );

  @Query(
    value = """
      SELECT COUNT(*)
      FROM registration r
      WHERE r.exam_session_id = :examSessionId
        AND r.kind::text = 'ADMISSION'
        AND r.state::text IN ('STARTED', 'SUBMITTED', 'COMPLETED')
        AND r.partial_exam_type::text IN (:partialExamTypes)
    """,
    nativeQuery = true
  )
  long countAdmissionRegistrations(
    @Param("examSessionId") long examSessionId,
    @Param("partialExamTypes") List<String> partialExamTypes
  );

  @Query(
    value = """
      SELECT r.id AS id, r.exam_session_id AS examSessionId, r.state::text AS state
      FROM registration r
      INNER JOIN exam_session es ON es.id = r.exam_session_id
      WHERE r.identity_id = :identityId
        AND r.state::text IN ('COMPLETED', 'SUBMITTED', 'STARTED')
        AND es.exam_date_id = :examDateId
        AND (es.id <> :examSessionId
             OR r.partial_exam_type::text = 'ALL_PARTS'
             OR :partialExamType IN ('ALL_PARTS', r.partial_exam_type::text))
      ORDER BY r.id
      LIMIT 1
    """,
    nativeQuery = true
  )
  Optional<ConflictingRegistrationProjection> findConflictingRegistration(
    @Param("identityId") long identityId,
    @Param("examDateId") long examDateId,
    @Param("examSessionId") long examSessionId,
    @Param("partialExamType") String partialExamType
  );

  /**
   * Exam sessions the queue-lifting job should try: those in the legacy eligibility window
   * (registration open, or closed with the exam still at least a week away) that have at least one
   * queued registration the lift can take.
   *
   * <p>Only a filter. Capacity is not decided here but in the lift statement itself, so a session
   * included needlessly costs one lift attempt that finds nothing.
   *
   * <p>The window is copied verbatim from legacy {@code select-participant-and-queue-count-by-exam-session},
   * including its use of the database's {@code current_date}. Unlike legacy's queue counts, which
   * also include {@code STARTED}, only {@code SUBMITTED} is considered: that is the one state the lift
   * can consume.
   */
  @Query(
    value = """
      SELECT es.id
      FROM exam_session es
      INNER JOIN exam_date ed ON es.exam_date_id = ed.id
      WHERE (
          within_dt_range(now(), ed.registration_start_date, ed.registration_end_date)
          OR (ed.registration_end_date <= current_date
              AND current_date + interval '1 week' <= ed.exam_date)
        )
        AND EXISTS (
          SELECT 1
          FROM registration r
          WHERE r.exam_session_id = es.id
            AND r.kind = 'QUEUE'
            AND r.state = 'SUBMITTED'
        )
      ORDER BY es.id
    """,
    nativeQuery = true
  )
  List<Long> findExamSessionIdsWithQueueToLift();

  int countByPersonOid(String personOid);

  @Query(
    "SELECT r FROM Registration r WHERE r.person.oid = ?1" +
    " AND r.state <> 'STARTED'" +
    " AND r.examSession.examDate.examDate >= ?2"
  )
  List<Registration> getByPersonOidAndExamDateFrom(final String personOid, final LocalDate examDateFrom);

  @Query(
    value = """
      SELECT r.id AS id,
          is_cancellable(r.id) AS cancellable,
          is_transferable(r.id) AS transferable,
          (SELECT COUNT(r2.id)
           FROM registration r2
           WHERE r2.exam_session_id = r.exam_session_id
             AND r2.id <> r.id
             AND r2.created < r.created
             AND r2.kind = 'QUEUE'
             AND r2.partial_exam_type = r.partial_exam_type
             AND r2.state IN ('STARTED', 'SUBMITTED')) AS positionInQueue
      FROM registration r
      WHERE r.id IN (:ids)
    """,
    nativeQuery = true
  )
  List<PersonRegistrationStatusProjection> getPersonRegistrationStatuses(@Param("ids") List<Long> ids);

  @Query(
    "SELECT r FROM Registration r WHERE r.person.oid = ?1" +
    " AND r.state = 'COMPLETED'" +
    " AND r.examSession.examDate.examDate = ?2" +
    " AND r.examSession.language = ?3" +
    " AND r.examSession.level = ?4"
  )
  List<Registration> findByOidAndExamDetails(
    final String oid,
    final LocalDate examDate,
    final String language,
    final String level
  );

  @Query(
    nativeQuery = true,
    value = """
      SELECT
        o.oid                                          AS organizerOid,
        ed.exam_date                                    AS examDate,
        es.language_code                                AS languageCode,
        es.level_code                                    AS levelCode,
        esl.post_office                                  AS municipality,
        es.max_participants                             AS maxParticipants,
        COUNT(*) FILTER (WHERE r.state = 'COMPLETED')    AS registeredCount,
        MAX(stats.peak_participants)                     AS peakParticipants,
        MAX(stats.peak_queue)                            AS peakQueue,
        CASE WHEN MAX(stats.peak_participants) >= es.max_participants
             THEN MAX(stats.max_participants_at)
             ELSE NULL END                               AS filledAt,
        CASE WHEN MAX(stats.peak_queue) > 0
             THEN MAX(stats.max_queue_at)
             ELSE NULL END                               AS queuePeakAt
      FROM exam_session es
      INNER JOIN exam_date ed              ON es.exam_date_id   = ed.id
      INNER JOIN organizer o               ON es.organizer_id   = o.id
      LEFT  JOIN exam_session_location esl ON esl.exam_session_id = es.id AND esl.lang = 'fi'
      LEFT  JOIN registration r            ON r.exam_session_id = es.id
      LEFT  JOIN (
        SELECT
          exam_session_id,
          MAX(max_participant_count) AS peak_participants,
          MAX(max_participants_at)   AS max_participants_at,
          MAX(max_queue_count)       AS peak_queue,
          MAX(max_queue_at)          AS max_queue_at
        FROM exam_session_statistics
        GROUP BY exam_session_id
      ) stats                              ON stats.exam_session_id = es.id
      WHERE ed.exam_date >= :from
        AND ed.exam_date <= :to
        AND es.language_code IN (:languageCodes)
        AND es.level_code    IN (:levelCodes)
        AND (CAST(:organizers AS text[]) IS NULL OR o.oid = ANY(CAST(:organizers AS text[])))
        AND (:municipality IS NULL
             OR LOWER(esl.post_office) LIKE '%' || LOWER(:municipality) || '%')
      GROUP BY o.oid, ed.exam_date, es.language_code, es.level_code, esl.post_office, es.max_participants
      ORDER BY ed.exam_date, o.oid, es.language_code, es.level_code
      """
  )
  List<StatisticsProjection> findStatisticsRows(
    @Param("from") LocalDate from,
    @Param("to") LocalDate to,
    @Param("languageCodes") List<String> languageCodes,
    @Param("levelCodes") List<String> levelCodes,
    @Param("organizers") String[] organizers,
    @Param("municipality") String municipality
  );

  /**
   * Report registrations by exam date, including those cancelled after payment. Free registrations
   * are flagged for zero compensation. A registration with several paid payments comes back once
   * for each payment.
   */
  @Query(
    nativeQuery = true,
    value = """
      SELECT
        r.id                               AS registrationId,
        CAST(r.state AS text)              AS registrationState,
        (fr.free_registration_id IS NOT NULL) AS freeRegistration,
        fr.source                          AS frSource,
        fr.is_foreign                      AS frIsForeign,
        fr.matriculation_exam              AS frMatriculationExam,
        fr.eb                              AS frEb,
        fr.dia                             AS frDia,
        fr.higher_education_concluded      AS frHigherEducationConcluded,
        fr.higher_education_enrolled       AS frHigherEducationEnrolled,
        p.oid                              AS personOid,
        p.last_name                        AS lastName,
        p.first_name                       AS firstName,
        p.email                            AS email,
        (epn.paid_at AT TIME ZONE 'UTC')   AS paidAt,
        epn.reference                      AS reference,
        es.id                              AS examSessionId,
        CAST(es.type AS text)              AS examSessionType,
        CAST(r.partial_exam_type AS text)  AS partialExamType,
        ed.exam_date                       AS examDate,
        oed.exam_date                      AS originalExamDate,
        es.language_code                   AS languageCode,
        es.level_code                      AS levelCode,
        o.oid                              AS organizerOid
      FROM registration r
      INNER JOIN person p           ON r.person_oid = p.oid
      INNER JOIN exam_session es    ON r.exam_session_id = es.id
      INNER JOIN exam_date ed       ON es.exam_date_id = ed.id
      INNER JOIN organizer o        ON es.organizer_id = o.id
      LEFT  JOIN exam_session oes   ON r.original_exam_session_id = oes.id
      LEFT  JOIN exam_date oed      ON oes.exam_date_id = oed.id
      LEFT  JOIN free_registration fr ON fr.registration_id = r.id
      LEFT  JOIN exam_payment_new epn ON epn.registration_id = r.id AND epn.state = 'PAID'
      WHERE r.state IN ('COMPLETED', 'PAID_AND_CANCELLED')
        AND (CAST(:examSessionId AS bigint) IS NULL OR es.id = :examSessionId)
        AND ed.exam_date >= :from
        AND ed.exam_date <= :to
        AND (CAST(:organizers AS text[]) IS NULL OR o.oid = ANY(CAST(:organizers AS text[])))
      ORDER BY r.id, epn.paid_at
      """
  )
  List<PaymentReportProjection> findPaymentReportRows(
    @Param("from") LocalDate from,
    @Param("to") LocalDate to,
    @Param("organizers") String[] organizers,
    @Param("examSessionId") Long examSessionId
  );

  /**
   * The last day a registration lifted from the queue can be paid, as shown in its email.
   * {@code expires_at} is {@code at_midnight(d)}, the end of day d in Helsinki, so the day to show
   * is the one before {@code expires_at}'s Helsinki date. Computed here rather than from
   * {@code Registration.expiresAt} because a timestamptz read as a LocalDateTime is in whatever
   * zone the JVM and Hibernate settings make it, and nothing pins those to Helsinki. Text, so that
   * no date conversion happens on the way out either.
   */
  @Query(
    value = """
      SELECT CAST(CAST(r.expires_at AT TIME ZONE 'Europe/Helsinki' AS date) - 1 AS text)
      FROM registration r
      WHERE r.id = :registrationId
      """,
    nativeQuery = true
  )
  String findQueueLiftPaymentDueDate(@Param("registrationId") long registrationId);

  @Modifying
  @Transactional
  @Query(
    value = """
UPDATE registration r SET
    state =
        CASE WHEN state = 'COMPLETED'::registration_state THEN 'PAID_AND_CANCELLED'::registration_state
             ELSE 'CANCELLED'::registration_state
        END
WHERE r.id = :registrationId
  AND r.state NOT IN ('CANCELLED', 'PAID_AND_CANCELLED')
  AND now() < (
      SELECT ed.exam_date FROM exam_date ed
      INNER JOIN exam_session es ON ed.id = es.exam_date_id
      WHERE es.id = r.exam_session_id)
""",
    nativeQuery = true
  )
  void cancel(@Param("registrationId") Long registrationId);

  @Query(
    "SELECT r.id AS id, r.examSession.id AS examSessionId, r.expiresAt AS expiresAt" +
    " FROM Registration r" +
    " WHERE r.identity.id = :identityId" +
    " AND r.state = :state" +
    " AND r.expiresAt > :now" +
    " ORDER BY r.expiresAt ASC, r.id ASC"
  )
  List<OpenRegistrationProjection> findOpenRegistrationsByIdentityId(
    @Param("identityId") long identityId,
    @Param("state") RegistrationState state,
    @Param("now") LocalDateTime now
  );
}
