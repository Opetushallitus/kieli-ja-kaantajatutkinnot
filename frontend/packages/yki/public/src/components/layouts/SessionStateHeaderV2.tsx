import { FC, useEffect } from 'react';
import { generatePath, matchPath, useLocation } from 'react-router';
import { APIResponseStatus } from 'shared/enums';

import { SessionStateHeaderView } from 'components/layouts/SessionStateHeaderView';
import { useAppDispatch, useAppSelector } from 'configs/redux';
import { APIEndpoints } from 'enums/api';
import { RegistrationRoutes } from 'features/registration/routes';
import { SessionV2User } from 'interfaces/session';
import { loadSessionV2 } from 'redux/reducers/sessionV2';
import { loadUserOpenRegistrations } from 'redux/reducers/userOpenRegistrations';
import { sessionV2Selector } from 'redux/selectors/sessionV2';
import { userOpenRegistrationsSelector } from 'redux/selectors/userOpenRegistrations';

const getUserName = (user: SessionV2User): string => {
  switch (user.auth_method) {
    case 'SUOMI_FI':
      return `${user.first_name ?? ''} ${user.last_name ?? ''}`.trim();
    case 'EMAIL':
      return user.email ?? '';
  }
};

/**
 * The session header when V2 is on: the session, open registrations and logout come from the Java backend.
 */
export const SessionStateHeaderV2: FC = () => {
  const location = useLocation();
  const dispatch = useAppDispatch();
  const { status: sessionStatus, user } = useAppSelector(sessionV2Selector);
  const { openRegistrations, status: openRegistrationsStatus } = useAppSelector(
    userOpenRegistrationsSelector,
  );
  const isAuthenticated = !!user;
  const notOnRegistrationPage =
    matchPath(RegistrationRoutes.ExamSessionRegistration, location.pathname) ===
      null &&
    matchPath(RegistrationRoutes.ExamSessionQueue, location.pathname) === null;
  const openRegistrationsCount =
    (notOnRegistrationPage && openRegistrations && openRegistrations.length) ||
    0;
  const exampleOpenRegistration =
    notOnRegistrationPage && openRegistrations && openRegistrations[0];

  useEffect(() => {
    if (sessionStatus === APIResponseStatus.NotStarted) {
      dispatch(loadSessionV2());
    }
  }, [dispatch, sessionStatus]);

  useEffect(() => {
    const needsUserOpenRegistrations =
      isAuthenticated &&
      notOnRegistrationPage &&
      openRegistrationsStatus === APIResponseStatus.NotStarted;

    if (needsUserOpenRegistrations) {
      dispatch(loadUserOpenRegistrations());
    }
  }, [
    isAuthenticated,
    notOnRegistrationPage,
    openRegistrationsStatus,
    dispatch,
  ]);

  if (!user) return <></>;

  return (
    <SessionStateHeaderView
      userName={getUserName(user)}
      logoutURL={APIEndpoints.LogoutV2}
      openRegistrationsCount={openRegistrationsCount}
      continueRegistrationPath={
        exampleOpenRegistration
          ? generatePath(RegistrationRoutes.ExamSessionRegistration, {
              examSessionId: exampleOpenRegistration.exam_session_id.toString(),
              registrationId:
                exampleOpenRegistration.registration_id.toString(),
            })
          : undefined
      }
    />
  );
};
