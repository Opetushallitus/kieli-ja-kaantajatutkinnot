import { APIResponseStatus } from 'shared/enums';

import { useAppSelector } from 'configs/redux';
import { examSessionSelector } from 'redux/selectors/examSession';
import { publicIntegrationAssistanceSelector } from 'redux/selectors/publicIntegrationAssistance';
import { registrationSelector } from 'redux/selectors/registration';
import { sessionSelector } from 'redux/selectors/session';
import { ExamSessionUtils } from 'utils/examSession';

export const useIntegrationAssistance = () => {
  const { examSession } = useAppSelector(examSessionSelector);
  const { loggedInSession } = useAppSelector(sessionSelector);
  const { registration } = useAppSelector(registrationSelector);
  const { status, registrationId, decision } = useAppSelector(
    publicIntegrationAssistanceSelector,
  );

  const isPossible =
    !!examSession &&
    ExamSessionUtils.integrationAssistancePossible(
      examSession,
      loggedInSession,
    );
  const isForCurrentRegistration =
    !!registration.id && registrationId === registration.id;
  const isPending =
    isPossible &&
    (!isForCurrentRegistration ||
      status === APIResponseStatus.NotStarted ||
      status === APIResponseStatus.InProgress);
  const isFree =
    isPossible &&
    isForCurrentRegistration &&
    status === APIResponseStatus.Success &&
    decision === 'FREE';

  return { isPossible, isPending, isFree };
};
