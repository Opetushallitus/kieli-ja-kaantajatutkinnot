package fi.oph.yki.repository;

import java.util.List;

/**
 * Native statements for expiring registrations. Kept apart from {@link RegistrationRepository}'s
 * query methods because Spring Data cannot return rows from a modifying query, and the ids of the
 * expired registrations are logged.
 *
 * <p>Each method expires the registrations and writes their EXPIRE change events in one statement,
 * so a registration that changes state between the two can never get an event without the expiry.
 * Each returns the ids of the registrations it expired.
 *
 * <p>Only registrations made by this backend are expired: legacy expires its own, with the old
 * EXPIRED state.
 */
public interface RegistrationExpiryRepository {
  /** STARTED, and the form was not submitted in time: EXPIRED_NOT_SUBMITTED. */
  List<Long> expireNotSubmitted();

  /** SUBMITTED admission, and not paid in time: EXPIRED_NOT_PAID. */
  List<Long> expireNotPaid();

  /** SUBMITTED in a queue, and the queue has ended one week before the exam date: EXPIRED_QUEUE. */
  List<Long> expireQueue();
}
