export enum AppConstants {
  CallerID = '1.2.246.562.10.00000000001.yki',
}

export enum AppRoutes {
  NotFoundPage = '*',
  ClerkRoot = '/yki/v2/virkailija',
  CustomerSearch = '/yki/v2/virkailija/asiakashaku',
  ClerkCustomerDetails = '/yki/v2/virkailija/asiakashaku/:personOid',
  ClerkExamDates = '/yki/v2/virkailija/tutkintopaivat',
  ClerkExamSession = '/yki/v2/virkailija/tilaisuus/:id',
  ClerkOrganizerRegister = '/yki/v2/virkailija/jarjestajarekisteri',
  ClerkAddOrganizer = '/yki/v2/virkailija/jarjestajarekisteri/lisaa',
  ClerkOrganizerRegisterDetails = '/yki/v2/virkailija/jarjestajarekisteri/:oid/tutkintotilaisuudet',
  ClerkPaymentReport = '/yki/v2/virkailija/maksuraportti',
  ClerkQuarantine = '/yki/v2/virkailija/osallistumiskiellot',
  Organizer = '/yki/v2/jarjestaja',
  OrganizerHome = '/yki/v2/jarjestaja/:oid',
  OrganizerCustomerSearch = '/yki/v2/jarjestaja/:oid/asiakashaku',
  OrganizerCustomerDetails = '/yki/v2/jarjestaja/:oid/asiakashaku/:personOid',
  OrganizerExamSession = '/yki/v2/jarjestaja/:oid/tilaisuus/:id',
  ClerkStatistics = '/yki/v2/virkailija/tilastot',
}

export enum ExamLanguage {
  ALL = 'all',
  DEU = 'deu',
  ENG = 'eng',
  FIN = 'fin',
  FRA = 'fra',
  ITA = 'ita',
  RUS = 'rus',
  SME = 'sme',
  SPA = 'spa',
  SWE = 'swe',
}

export enum ExamLevel {
  ALL = 'ALL',
  PERUS = 'PERUS',
  KESKI = 'KESKI',
  YLIN = 'YLIN',
}

export enum GenderEnum {
  Male = 'male',
  Female = 'female',
  Other = 'other',
  PreferNotToDisclose = 'preferNotToDisclose',
}

export enum ExamSessionType {
  FULL = 'FULL',
  READ_SPEAK = 'READ_SPEAK',
  LISTEN_WRITE = 'LISTEN_WRITE',
}

export enum RegistrationKind {
  Admission = 'ADMISSION',
  Queue = 'QUEUE',
}

export enum RegistrationStates {
  Completed = 'COMPLETED',
  Submitted = 'SUBMITTED',
  Started = 'STARTED',
  Expired = 'EXPIRED',
  ExpiredNotSubmitted = 'EXPIRED_NOT_SUBMITTED',
  ExpiredNotPaid = 'EXPIRED_NOT_PAID',
  ExpiredQueue = 'EXPIRED_QUEUE',
  Cancelled = 'CANCELLED',
  PaidAndCancelled = 'PAID_AND_CANCELLED',
  Unknown = 'UNKNOWN',
}
