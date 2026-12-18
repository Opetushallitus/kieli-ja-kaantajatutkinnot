package fi.oph.yki.repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.List;
import org.springframework.transaction.annotation.Transactional;

/*
 Each backend expires the registrations it created. This backend sets identity_id on every
 registration and legacy never does, so legacy expires those with identity_id NULL.
*/
public class RegistrationExpiryRepositoryImpl implements RegistrationExpiryRepository {

  private static final String EXPIRE_NOT_SUBMITTED =
    """
    UPDATE registration
    SET state    = 'EXPIRED_NOT_SUBMITTED'::registration_state,
        modified = current_timestamp
    WHERE identity_id IS NOT NULL
      AND state = 'STARTED'
      AND expires_at < current_timestamp
    RETURNING id, exam_session_id, state, kind
    """;

  private static final String EXPIRE_NOT_PAID =
    """
    UPDATE registration
    SET state    = 'EXPIRED_NOT_PAID'::registration_state,
        modified = current_timestamp
    WHERE identity_id IS NOT NULL
      AND state = 'SUBMITTED'
      AND kind = 'ADMISSION'
      AND expires_at < current_timestamp
    RETURNING id, exam_session_id, state, kind
    """;

  private static final String EXPIRE_QUEUE =
    """
    UPDATE registration r
    SET state    = 'EXPIRED_QUEUE'::registration_state,
        modified = current_timestamp
    FROM exam_session es
    INNER JOIN exam_date ed ON ed.id = es.exam_date_id
    WHERE r.exam_session_id = es.id
      AND r.identity_id IS NOT NULL
      AND r.kind = 'QUEUE'
      AND r.state = 'SUBMITTED'
      AND ed.exam_date < (current_date + interval '1 week')
    RETURNING r.id, r.exam_session_id, r.state, r.kind
    """;

  // Written from the row after the update, as in legacy. The legacy statistics job reads these.
  private static final String INSERT_CHANGE_EVENTS =
    """
    INSERT INTO registration_change_event (event, registration_id, exam_session_id, registration_state, registration_kind, author_type)
    SELECT 'EXPIRE', id, exam_session_id, state, kind, 'AUTOMATION'
    FROM expired
    RETURNING registration_id
    """;

  @PersistenceContext
  private EntityManager entityManager;

  @Override
  @Transactional
  public List<Long> expireNotSubmitted() {
    return expire(EXPIRE_NOT_SUBMITTED);
  }

  @Override
  @Transactional
  public List<Long> expireNotPaid() {
    return expire(EXPIRE_NOT_PAID);
  }

  @Override
  @Transactional
  public List<Long> expireQueue() {
    return expire(EXPIRE_QUEUE);
  }

  private List<Long> expire(final String update) {
    @SuppressWarnings("unchecked")
    final List<Number> ids = entityManager
      .createNativeQuery("WITH expired AS (" + update + ")\n" + INSERT_CHANGE_EVENTS)
      .getResultList();

    return ids.stream().map(Number::longValue).sorted().toList();
  }
}
