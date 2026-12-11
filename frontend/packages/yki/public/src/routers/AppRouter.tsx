import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import { FC, useEffect } from 'react';
import {
  createBrowserRouter,
  createRoutesFromElements,
  Outlet,
  Route,
  RouterProvider,
} from 'react-router';
import {
  CustomButtonLink,
  Notifier,
  NotifierContextProvider,
  ScrollToTop,
} from 'shared/components';
import { APIResponseStatus, Variant } from 'shared/enums';
import { TitlePage, TitlePageProps } from 'shared/utils';

import { Header } from 'components/layouts/Header';
import { NewYkiFooter } from 'components/layouts/NewYkiFooter';
import { useCommonTranslation } from 'configs/i18n';
import { useAppDispatch, useAppSelector } from 'configs/redux';
import { AppRoutes, RegistrationKind } from 'enums/app';
import { ExamDetailsPage as V2ExamDetailsPage } from 'features/registration/pages/ExamDetailsPage';
import { FreeRegistrationSuccessPage as V2FreeRegistrationSuccessPage } from 'features/registration/pages/FreeRegistrationSuccessPage';
import { InitRegistrationPage as V2InitRegistrationPage } from 'features/registration/pages/InitRegistrationPage';
import { RegistrationPage as V2RegistrationPage } from 'features/registration/pages/RegistrationPage';
import { RegistrationPaymentStatusPage as V2RegistrationPaymentStatusPage } from 'features/registration/pages/RegistrationPaymentStatusPage';
import { RegistrationRoutes } from 'features/registration/routes';
import { useAPIErrorToast } from 'hooks/useAPIErrorToast';
import { YkiThemeProvider } from 'ophTheme/YkiThemeProvider';
import { AccessibilityStatementPage } from 'pages/AccessibilityStatementPage';
import { ConfirmRegistrationPage } from 'pages/ConfirmRegistrationPage';
import { EvaluationOrderPage } from 'pages/EvaluationOrderPage';
import { EvaluationOrderStatusPage } from 'pages/EvaluationOrderStatusPage';
import { ExamDetailsPage } from 'pages/ExamDetailsPage';
import { ExpiredLoginLinkPage } from 'pages/ExpiredLoginLinkPage';
import { FreeRegistrationSuccessPage } from 'pages/FreeRegistrationSuccessPage';
import { InitRegistrationPage } from 'pages/InitRegistrationPage';
import { LogoutSuccess } from 'pages/LogoutSuccess';
import { ModifyContactDetailsPage } from 'pages/ModifyContactDetailsPage';
import { NotFoundPage } from 'pages/NotFoundPage';
import { ReassessmentPage } from 'pages/ReassessmentPage';
import { RegistrationPage } from 'pages/RegistrationPage';
import { RegistrationPaymentStatusPage } from 'pages/RegistrationPaymentStatusPage';
import { UserDetailsPage } from 'pages/UserDetailsPage';
import { loadFeatureFlags } from 'redux/reducers/featureFlags';
import { loadSession } from 'redux/reducers/session';
import { featureFlagsSelector } from 'redux/selectors/featureFlags';
import { sessionSelector } from 'redux/selectors/session';
const ErrorToast = () => {
  useAPIErrorToast();

  return <></>;
};

// Trigger CI
const YkiTitlePage = ({ title, children }: TitlePageProps) => {
  const translateCommon = useCommonTranslation();
  const appTitle = translateCommon('appTitle');

  const createTitle = (title: string) =>
    translateCommon('pageTitle.' + title) + ' - ' + appTitle;

  return (
    <TitlePage title={createTitle(title)} className="title-page">
      {children}
    </TitlePage>
  );
};

const FrontPage = (
  <YkiTitlePage title="registration">
    <RegistrationPage />
  </YkiTitlePage>
);

const UserPortalSubPage = ({ title, children }: TitlePageProps) => {
  const translateCommon = useCommonTranslation();

  return (
    <YkiTitlePage title={title}>
      <div className="rows gapped-xxl">
        <div className="columns">
          <CustomButtonLink
            to={AppRoutes.UserDetails}
            startIcon={<ArrowBackIcon />}
            variant={Variant.Text}
            sx={{ color: 'text.primary' }}
          >
            {translateCommon('back')}
          </CustomButtonLink>
        </div>
        {children}
      </div>
    </YkiTitlePage>
  );
};

export const AppRouter: FC = () => {
  const sessionStatus = useAppSelector(sessionSelector).status;
  const featureFlagsStatus = useAppSelector(featureFlagsSelector).status;
  const dispatch = useAppDispatch();

  useEffect(() => {
    if (featureFlagsStatus === APIResponseStatus.NotStarted) {
      dispatch(loadFeatureFlags());
    }
  }, [dispatch, featureFlagsStatus]);

  useEffect(() => {
    if (sessionStatus === APIResponseStatus.NotStarted) {
      dispatch(loadSession());
    }
  }, [dispatch, sessionStatus]);

  const Root = (
    <div className="app">
      <NotifierContextProvider>
        <YkiThemeProvider>
          <Header />
          <ErrorToast />
          <Notifier />
          <ScrollToTop />
          <main className="content" id="main-content">
            <div className="content__container">
              <Outlet />
            </div>
          </main>
          {<NewYkiFooter />}
        </YkiThemeProvider>
      </NotifierContextProvider>
    </div>
  );

  const router = createBrowserRouter(
    createRoutesFromElements(
      <Route path={AppRoutes.PublicRoot} element={Root}>
        <Route index={true} element={FrontPage} />
        <Route path={AppRoutes.Registration} element={FrontPage} />
        <Route
          path={RegistrationRoutes.Registration}
          element={
            <YkiTitlePage title="registration">
              <V2RegistrationPage />
            </YkiTitlePage>
          }
        />
        <Route
          path={RegistrationRoutes.ExamSession}
          element={
            <YkiTitlePage title="registration">
              <V2InitRegistrationPage />
            </YkiTitlePage>
          }
        />
        <Route
          path={RegistrationRoutes.ExamSessionRegistration}
          element={
            <YkiTitlePage title="examDetails">
              <V2ExamDetailsPage />
            </YkiTitlePage>
          }
        />
        <Route
          path={RegistrationRoutes.ExamSessionQueue}
          element={
            <YkiTitlePage title="examDetails">
              <V2ExamDetailsPage />
            </YkiTitlePage>
          }
        />
        <Route
          path={RegistrationRoutes.RegistrationPaymentStatus}
          element={
            <YkiTitlePage title="registrationPaymentStatus">
              <V2RegistrationPaymentStatusPage />
            </YkiTitlePage>
          }
        />
        <Route
          path={RegistrationRoutes.FreeRegistrationSuccess}
          element={
            <YkiTitlePage title="freeRegistrationSuccess">
              <V2FreeRegistrationSuccessPage />
            </YkiTitlePage>
          }
        />

        <Route
          path={AppRoutes.ExamSession}
          element={
            <YkiTitlePage title="registration">
              <InitRegistrationPage />
            </YkiTitlePage>
          }
        />
        <Route
          path={AppRoutes.ExamSessionRegistration}
          element={
            <YkiTitlePage title="examDetails">
              <ExamDetailsPage registrationKind={RegistrationKind.Admission} />
            </YkiTitlePage>
          }
        />
        <Route
          path={AppRoutes.ExamSessionQueue}
          element={
            <YkiTitlePage title="examDetails">
              <ExamDetailsPage registrationKind={RegistrationKind.Queue} />
            </YkiTitlePage>
          }
        />
        <Route
          path={AppRoutes.RegistrationPaymentStatus}
          element={
            <YkiTitlePage title="registrationPaymentStatus">
              <RegistrationPaymentStatusPage />
            </YkiTitlePage>
          }
        />
        <Route
          path={AppRoutes.FreeRegistrationSuccess}
          element={
            <YkiTitlePage title="freeRegistrationSuccess">
              <FreeRegistrationSuccessPage />
            </YkiTitlePage>
          }
        />
        <Route
          path={AppRoutes.Reassessment}
          element={
            <YkiTitlePage title="reassessment">
              <ReassessmentPage />
            </YkiTitlePage>
          }
        />
        <Route
          path={AppRoutes.ReassessmentOrder}
          element={
            <YkiTitlePage title="evaluationOrder">
              <EvaluationOrderPage />
            </YkiTitlePage>
          }
        />
        <Route
          path={AppRoutes.ReassessmentOrderStatus}
          element={
            <YkiTitlePage title="evaluationOrderStatus">
              <EvaluationOrderStatusPage />
            </YkiTitlePage>
          }
        />
        <Route
          path={AppRoutes.AccessibilityStatementPage}
          element={
            <YkiTitlePage title="accessibilityStatement">
              <AccessibilityStatementPage />
            </YkiTitlePage>
          }
        />
        <Route
          path={AppRoutes.UserDetails}
          element={
            <YkiTitlePage title="userDetails">
              <UserDetailsPage />
            </YkiTitlePage>
          }
        />
        <Route
          path={AppRoutes.ModifyContactDetails}
          element={
            <UserPortalSubPage title="modifyContactDetails">
              <ModifyContactDetailsPage />
            </UserPortalSubPage>
          }
        />
        <Route
          path={AppRoutes.ConfirmRegistration}
          element={
            <UserPortalSubPage title="transferRegistration">
              <ConfirmRegistrationPage />
            </UserPortalSubPage>
          }
        />
        <Route
          path={AppRoutes.ExpiredLoginLinkPage}
          element={
            <UserPortalSubPage title="expiredLoginLink">
              <ExpiredLoginLinkPage />
            </UserPortalSubPage>
          }
        />
        <Route
          path={AppRoutes.LogoutSuccess}
          element={
            <YkiTitlePage title="logoutSuccess">
              <LogoutSuccess />
            </YkiTitlePage>
          }
        />
        <Route
          path={AppRoutes.NotFoundPage}
          element={
            <YkiTitlePage title="notFound">
              <NotFoundPage />
            </YkiTitlePage>
          }
        />
      </Route>,
    ),
  );

  return <RouterProvider router={router} />;
};
