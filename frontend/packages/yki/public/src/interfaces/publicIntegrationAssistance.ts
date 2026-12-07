import { APIResponseStatus } from 'shared/enums';

type IntegrationAssistanceDecision =
  | 'FREE'
  | 'NOT_ELIGIBLE'
  | 'ALREADY_USED'
  | 'UNAVAILABLE';

export interface PublicIntegrationAssistanceResponse {
  decision: IntegrationAssistanceDecision;
  freeRegistrationId?: number;
  otherPartialExamRegistered: boolean;
}

export interface PublicIntegrationAssistanceState {
  status: APIResponseStatus;
  registrationId?: number;
  decision?: IntegrationAssistanceDecision;
  otherPartialExamRegistered?: boolean;
}
