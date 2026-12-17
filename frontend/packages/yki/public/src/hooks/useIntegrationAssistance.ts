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
  const { registration, initRegistration } =
    useAppSelector(registrationSelector);
  const { status, registrationId, decision, otherPartialExamRegistered } =
    useAppSelector(publicIntegrationAssistanceSelector);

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
  const otherPartialExamType = ExamSessionUtils.getOtherPartialExamType(
    initRegistration.partialExamType,
  );
  // The other partial exam of the same exam session is still free to register to.
  const isFirstPartialExam =
    isFree && !!otherPartialExamType && otherPartialExamRegistered === false;

  return {
    isPossible,
    isPending,
    isFree,
    isFirstPartialExam,
    otherPartialExamType,
  };
};
