package fi.oph.yki.model.type;

public enum RegistrationState {
  COMPLETED,
  SUBMITTED,
  STARTED,
  EXPIRED,
  EXPIRED_NOT_SUBMITTED,
  EXPIRED_NOT_PAID,
  EXPIRED_QUEUE,
  CANCELLED,
  PAID_AND_CANCELLED;

  /** EXPIRED is written by the legacy backend, the others by this one. */
  public boolean isExpired() {
    return this == EXPIRED || this == EXPIRED_NOT_SUBMITTED || this == EXPIRED_NOT_PAID || this == EXPIRED_QUEUE;
  }
}
// PENDING,
// APPROVED,
// REJECTED,
// INFORMATION_REQUESTED,
// INFORMATION_REQUEST_ANSWERED,
