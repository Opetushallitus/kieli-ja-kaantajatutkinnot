import { FC, useEffect } from 'react';
import { generatePath, matchPath, useLocation } from 'react-router';
import { APIResponseStatus } from 'shared/enums';

import { SessionStateHeaderView } from 'components/layouts/SessionStateHeaderView';
import { useAppDispatch, useAppSelector } from 'configs/redux';
import { APIEndpoints } from 'enums/api';
import { AppRoutes } from 'enums/app';
import {
  CasAuthenticatedClerkSession,
  EmailAuthenticatedSession,
  SuomiFiAuthenticatedSession,
} from 'interfaces/session';
import { loadUserOpenRegistrations } from 'redux/reducers/userOpenRegistrations';
import { sessionSelector } from 'redux/selectors/session';
import { userOpenRegistrationsSelector } from 'redux/selectors/userOpenRegistrations';

const getUserName = (
  user:
    | EmailAuthenticatedSession
    | SuomiFiAuthenticatedSession
    | CasAuthenticatedClerkSession,
): string => {
  switch (user['auth-method']) {
    case 'SUOMIFI':
      return `${user.identity.first_name} ${user.identity.last_name}`;
    case 'EMAIL':
      return user.identity['email'];
    case 'CAS':
      return user.identity.username;
  }
};

const generateLogoutURL = () => {
  return `${APIEndpoints.Logout}?redirect=${window.location.origin}${AppRoutes.LogoutSuccess}`;
};

export const SessionStateHeader: FC = () => {
  const location = useLocation();
  const { openRegistrations, status: openRegistrationsStatus } = useAppSelector(
    userOpenRegistrationsSelector,
  );
  const session = useAppSelector(sessionSelector).loggedInSession;
  const dispatch = useAppDispatch();
  const isAuthenticated = session && session.identity !== null;
  const notOnRegistrationPage =
    matchPath(AppRoutes.ExamSessionRegistration, location.pathname) === null &&
    matchPath(AppRoutes.ExamSessionQueue, location.pathname) === null;
  const openRegistrationsCount =
    (notOnRegistrationPage && openRegistrations && openRegistrations.length) ||
    0;
  const exampleOpenRegistration =
    notOnRegistrationPage && openRegistrations && openRegistrations[0];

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

  if (!isAuthenticated) return <></>;

  return (
    <SessionStateHeaderView
      userName={getUserName(session)}
      logoutURL={generateLogoutURL()}
      openRegistrationsCount={openRegistrationsCount}
      continueRegistrationPath={
        exampleOpenRegistration
          ? generatePath(AppRoutes.ExamSessionRegistration, {
              examSessionId: exampleOpenRegistration.exam_session_id.toString(),
              registrationId:
                exampleOpenRegistration.registration_id.toString(),
            })
          : undefined
      }
    />
  );
};
