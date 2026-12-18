package fi.oph.yki.repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import java.sql.Date;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Repository;

/**
 * Native bulk cleanup statements, executed within the cleanup service's batch transaction.
 * Like queue lifting, the locking and dependent-row changes use PostgreSQL SQL without loading
 * the registration entity graph into the persistence context.
 */
@Repository
public class AbandonedRegistrationCleanupRepository {

  public record Candidate(long id, Long identityId) {}

  @PersistenceContext
  private EntityManager entityManager;

  public List<Candidate> lockCandidates(final LocalDate today, final long afterId, final int limit) {
    @SuppressWarnings("unchecked")
    final List<Object[]> rows = query(
      """
      SELECT r.id, r.identity_id
      FROM registration r
      JOIN exam_session es ON es.id = r.exam_session_id
      JOIN exam_date ed ON ed.id = es.exam_date_id
      WHERE r.id > :afterId
        AND r.state = 'STARTED' AND r.form IS NULL
        AND ed.exam_date + INTERVAL '2 months' <= :today
      ORDER BY r.id
      LIMIT :limit
      FOR UPDATE OF r SKIP LOCKED
      FOR SHARE OF es, ed SKIP LOCKED
      """,
      Map.of("today", Date.valueOf(today), "afterId", afterId, "limit", limit)
    )
      .getResultList();
    return rows
      .stream()
      .map(row -> new Candidate(((Number) row[0]).longValue(), row[1] == null ? null : ((Number) row[1]).longValue()))
      .toList();
  }

  public Set<Long> findInconsistentRegistrations(final List<Long> ids) {
    final Map<String, ?> params = Map.of("ids", ids);
    final Set<Long> inconsistent = new HashSet<>(
      queryIds(
        """
        SELECT r.id FROM registration r WHERE r.id IN (:ids) AND (
          r.is_transfered OR r.original_exam_session_id IS NOT NULL
          OR r.quarantine_id IS NOT NULL OR r.reviewed IS NOT NULL
          OR EXISTS (SELECT 1 FROM payment p WHERE p.registration_id = r.id)
          OR EXISTS (SELECT 1 FROM exam_payment_new p WHERE p.registration_id = r.id)
          OR EXISTS (SELECT 1 FROM registration_payment p WHERE p.registration_id = r.id)
          OR EXISTS (SELECT 1 FROM registration_evaluation e WHERE e.registration_id = r.id)
          OR EXISTS (SELECT 1 FROM quarantine_review q WHERE q.registration_id = r.id)
          OR EXISTS (
            SELECT 1 FROM registration_change_event e WHERE e.registration_id = r.id
              AND (e.registration_state <> 'STARTED' OR e.event NOT IN ('INIT', 'START'))
          )
          OR EXISTS (
            SELECT 1 FROM free_registration f
            JOIN registration other ON other.free_registration_id = f.free_registration_id
            WHERE f.registration_id = r.id AND other.id <> r.id
          )
        )
        """,
        params
      )
    );
    // These models exist, but their tables are absent from this backend's migrations. If a
    // deployment has them, preserve applications with supporting documents or review history.
    // Table names below are fixed identifiers, never user input.
    for (final String table : List.of("free_attachment", "free_comment", "free_supplement_req")) {
      if (
        Boolean.TRUE.equals(query("SELECT to_regclass(:table) IS NOT NULL", Map.of("table", table)).getSingleResult())
      ) {
        inconsistent.addAll(
          queryIds(
            "SELECT f.registration_id FROM free_registration f JOIN " +
            table +
            " child ON child.free_registration_id = f.free_registration_id WHERE f.registration_id IN (:ids)",
            params
          )
        );
      }
    }
    return inconsistent;
  }

  public void lockIdentities(final List<Long> ids) {
    if (!ids.isEmpty()) {
      // A following DELETE gets a fresh snapshot after any concurrent reference creation commits.
      queryIds("SELECT id FROM identity WHERE id IN (:ids) ORDER BY id FOR UPDATE", Map.of("ids", ids));
    }
  }

  public int deleteLoginLinks(final List<Long> ids) {
    return (
      update("DELETE FROM registration_login_link WHERE registration_id IN (:ids)", Map.of("ids", ids)) +
      update("DELETE FROM login_link WHERE registration_id IN (:ids)", Map.of("ids", ids))
    );
  }

  public int deletePaymentLinks(final List<Long> ids) {
    return update("DELETE FROM registration_payment_link WHERE registration_id IN (:ids)", Map.of("ids", ids));
  }

  public int releaseTickets(final List<Long> ids) {
    return update(
      "UPDATE exam_session_ticket SET registration_id = NULL WHERE registration_id IN (:ids)",
      Map.of("ids", ids)
    );
  }

  public int deleteChangeEvents(final List<Long> ids) {
    return update("DELETE FROM registration_change_event WHERE registration_id IN (:ids)", Map.of("ids", ids));
  }

  public int deleteFreeRegistrations(final List<Long> ids) {
    return update("DELETE FROM free_registration WHERE registration_id IN (:ids)", Map.of("ids", ids));
  }

  public int deleteRegistrations(final List<Long> ids) {
    return update("DELETE FROM registration WHERE id IN (:ids)", Map.of("ids", ids));
  }

  public int deleteUnreferencedIdentities(final List<Long> ids) {
    if (ids.isEmpty()) {
      return 0;
    }
    return update(
      """
      DELETE FROM identity i WHERE i.id IN (:ids)
        AND NOT EXISTS (SELECT 1 FROM registration r WHERE r.identity_id = i.id)
        AND NOT EXISTS (SELECT 1 FROM registration_login_link l WHERE l.identity_id = i.id)
        AND NOT EXISTS (SELECT 1 FROM registration_payment_link l WHERE l.identity_id = i.id)
      """,
      Map.of("ids", ids)
    );
  }

  private Query query(final String sql, final Map<String, ?> parameters) {
    final Query query = entityManager.createNativeQuery(sql);
    parameters.forEach(query::setParameter);
    return query;
  }

  private List<Long> queryIds(final String sql, final Map<String, ?> parameters) {
    final List<?> rows = query(sql, parameters).getResultList();
    return rows.stream().map(row -> ((Number) row).longValue()).toList();
  }

  private int update(final String sql, final Map<String, ?> parameters) {
    return query(sql, parameters).executeUpdate();
  }
}
