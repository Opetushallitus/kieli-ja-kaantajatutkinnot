package fi.oph.yki.repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;

/** Native bulk deletes within the cleanup service's transaction, without explicit locking queries. */
@Repository
public class AbandonedRegistrationCleanupRepository {

  public record DeletedRegistration(long id, Long identityId) {}

  // Use the same guards when selecting a batch and deleting it. Selection does not lock rows:
  // the DELETE must recheck state, form, exam date and references before removing anything.
  private static final String REMOVABLE_REGISTRATION =
    """
    r.state = 'STARTED' AND r.form IS NULL
    AND EXISTS (
      SELECT 1 FROM exam_session es JOIN exam_date ed ON ed.id = es.exam_date_id
      WHERE es.id = r.exam_session_id AND ed.exam_date + INTERVAL '2 months' <= :today
    )
    AND NOT r.is_transfered AND r.original_exam_session_id IS NULL
    AND r.quarantine_id IS NULL AND r.reviewed IS NULL
    AND NOT EXISTS (SELECT 1 FROM registration_login_link l WHERE l.registration_id = r.id)
    AND NOT EXISTS (SELECT 1 FROM login_link l WHERE l.registration_id = r.id)
    AND NOT EXISTS (SELECT 1 FROM registration_payment_link l WHERE l.registration_id = r.id)
    AND NOT EXISTS (SELECT 1 FROM free_registration f WHERE f.registration_id = r.id)
    AND NOT EXISTS (SELECT 1 FROM registration_change_event e WHERE e.registration_id = r.id)
    AND NOT EXISTS (SELECT 1 FROM exam_session_ticket t WHERE t.registration_id = r.id)
    AND NOT EXISTS (SELECT 1 FROM payment p WHERE p.registration_id = r.id)
    AND NOT EXISTS (SELECT 1 FROM exam_payment_new p WHERE p.registration_id = r.id)
    AND NOT EXISTS (SELECT 1 FROM registration_payment p WHERE p.registration_id = r.id)
    AND NOT EXISTS (SELECT 1 FROM registration_evaluation e WHERE e.registration_id = r.id)
    AND NOT EXISTS (SELECT 1 FROM quarantine_review q WHERE q.registration_id = r.id)
    """;

  @PersistenceContext
  private EntityManager entityManager;

  public List<Long> findCandidateIds(final LocalDate today, final long afterId, final int limit) {
    final List<?> rows = query(
      "SELECT r.id FROM registration r WHERE r.id > :afterId AND " +
      REMOVABLE_REGISTRATION +
      " ORDER BY r.id LIMIT :limit",
      Map.of("today", Date.valueOf(today), "afterId", afterId, "limit", limit)
    )
      .getResultList();
    return rows.stream().map(row -> ((Number) row).longValue()).toList();
  }

  public List<DeletedRegistration> deleteRegistrations(final LocalDate today, final List<Long> ids) {
    if (ids.isEmpty()) {
      return List.of();
    }
    @SuppressWarnings("unchecked")
    final List<Object[]> rows = query(
      "DELETE FROM registration r WHERE r.id IN (:ids) AND " +
      REMOVABLE_REGISTRATION +
      " RETURNING r.id, r.identity_id",
      Map.of("today", Date.valueOf(today), "ids", ids)
    )
      .getResultList();
    // RETURNING, rather than the earlier selection, identifies the identities actually released.
    return rows
      .stream()
      .map(row ->
        new DeletedRegistration(((Number) row[0]).longValue(), row[1] == null ? null : ((Number) row[1]).longValue())
      )
      .toList();
  }

  public int deleteUnreferencedIdentities(final List<Long> ids) {
    if (ids.isEmpty()) {
      return 0;
    }
    return query(
      """
      DELETE FROM identity i WHERE i.id IN (:ids)
        AND NOT EXISTS (SELECT 1 FROM registration r WHERE r.identity_id = i.id)
        AND NOT EXISTS (SELECT 1 FROM registration_login_link l WHERE l.identity_id = i.id)
        AND NOT EXISTS (SELECT 1 FROM registration_payment_link l WHERE l.identity_id = i.id)
      """,
      Map.of("ids", ids)
    )
      .executeUpdate();
  }

  private Query query(final String sql, final Map<String, ?> parameters) {
    final Query query = entityManager.createNativeQuery(sql);
    parameters.forEach(query::setParameter);
    return query;
  }
}
