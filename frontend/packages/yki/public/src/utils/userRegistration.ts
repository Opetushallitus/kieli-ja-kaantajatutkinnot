import { RegistrationKind, RegistrationStates } from 'enums/app';
import { PersonRegistrations } from 'interfaces/userDetails';

export class UserRegistrationUtils {
  static hasQueueEnded(registration: PersonRegistrations) {
    return (
      registration.kind === RegistrationKind.Queue &&
      [
        RegistrationStates.Submitted,
        RegistrationStates.Expired,
        RegistrationStates.ExpiredQueue,
      ].includes(registration.state) &&
      registration.queueEnded === true
    );
  }

  static isCancelled(registration: PersonRegistrations) {
    return (
      [
        RegistrationStates.Cancelled,
        RegistrationStates.Expired,
        RegistrationStates.ExpiredNotSubmitted,
        RegistrationStates.ExpiredNotPaid,
        RegistrationStates.ExpiredQueue,
        RegistrationStates.PaidAndCancelled,
      ].includes(registration.state) ||
      UserRegistrationUtils.hasQueueEnded(registration)
    );
  }
}
