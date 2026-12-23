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
  // the DELETE must recheck state, form and exam date before removing anything.
  private static final String REMOVABLE_REGISTRATION =
    """
    r.state = 'STARTED' AND r.form IS NULL
    AND EXISTS (
      SELECT 1 FROM exam_session es JOIN exam_date ed ON ed.id = es.exam_date_id
      WHERE es.id = r.exam_session_id AND ed.exam_date + INTERVAL '2 months' <= :today
    )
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

  /** Delete only draft data owned by these registrations; the service rolls back if a parent is retained. */
  public void deleteDraftData(final List<Long> ids) {
    if (ids.isEmpty()) {
      return;
    }
    for (final String table : List.of("registration_login_link", "login_link")) {
      query("DELETE FROM " + table + " WHERE registration_id IN (:ids)", Map.of("ids", ids)).executeUpdate();
    }
    // These modeled tables are not present in every deployed schema or in the bootstrap dump.
    for (final String table : List.of("free_attachment", "free_comment", "free_supplement_req")) {
      if ((Boolean) query("SELECT to_regclass(:table) IS NOT NULL", Map.of("table", table)).getSingleResult()) {
        query(
          "DELETE FROM " +
          table +
          " WHERE free_registration_id IN " +
          "(SELECT free_registration_id FROM free_registration WHERE registration_id IN (:ids))",
          Map.of("ids", ids)
        )
          .executeUpdate();
      }
    }
    query("DELETE FROM free_registration WHERE registration_id IN (:ids)", Map.of("ids", ids)).executeUpdate();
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
