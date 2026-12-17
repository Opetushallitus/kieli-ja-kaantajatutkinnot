import { AppBar, Toolbar } from '@mui/material';
import { useEffect } from 'react';
import { Link } from 'react-router';
import { CookieBanner } from 'shared/components';
import { APIResponseStatus, AppLanguage } from 'shared/enums';
import { useWindowProperties } from 'shared/hooks';
import { LangSelector, SkipLink } from 'shared/ods-components';

import { OPHLogoViewer } from 'components/elements/OPHLogoViewer';
import { PublicNavigationLinks } from 'components/layouts/publicHeader/PublicNavigationLinks';
import { SessionStateHeader } from 'components/layouts/SessionStateHeader';
import { SessionStateHeaderV2 } from 'components/layouts/SessionStateHeaderV2';
import { Text } from 'components/Text';
import {
  changeLang,
  getCurrentLang,
  getSupportedLangs,
  useCommonTranslation,
  usePublicTranslation,
} from 'configs/i18n';
import { useAppDispatch, useAppSelector } from 'configs/redux';
import { AppRoutes } from 'enums/app';
import { loadSessionV2 } from 'redux/reducers/sessionV2';
import {
  featureFlagsLoadedSelector,
  isV2EnabledSelector,
} from 'redux/selectors/featureFlags';
import { sessionV2Selector } from 'redux/selectors/sessionV2';

/**
 * When V2 is on, a user logged in on the Java backend gets the V2 header.
 * Otherwise the legacy header shows the legacy session, if there is one.
 */
const SessionState = () => {
  const dispatch = useAppDispatch();
  const isFeatureFlagsLoaded = useAppSelector(featureFlagsLoadedSelector);
  const isV2Enabled = useAppSelector(isV2EnabledSelector);
  const { status: sessionV2Status, user: sessionV2User } =
    useAppSelector(sessionV2Selector);
  const isSessionV2Loaded =
    sessionV2Status === APIResponseStatus.Success ||
    sessionV2Status === APIResponseStatus.Error;

  useEffect(() => {
    if (isV2Enabled && sessionV2Status === APIResponseStatus.NotStarted) {
      dispatch(loadSessionV2());
    }
  }, [dispatch, isV2Enabled, sessionV2Status]);

  if (!isFeatureFlagsLoaded || (isV2Enabled && !isSessionV2Loaded)) {
    return null;
  }

  return isV2Enabled && sessionV2User ? (
    <SessionStateHeaderV2 />
  ) : (
    <SessionStateHeader />
  );
};

export const Header = (): JSX.Element => {
  const translateCommon = useCommonTranslation();
  const [finnish, swedish, english] = getSupportedLangs();
  const { t } = usePublicTranslation({
    keyPrefix: 'yki.component.cookieBanner',
  });

  const langDict = new Map<string, AppLanguage>([
    [translateCommon('header.lang.fi'), finnish],
    [translateCommon('header.lang.sv'), swedish],
    [translateCommon('header.lang.en'), english],
  ]);

  const logoRedirectURL = AppRoutes.Registration;
  const { isDesktopXS } = useWindowProperties();

  return (
    <>
      <SkipLink
        href="#main-content"
        text={translateCommon('header.accessibility.continueToMain')}
      />
      <AppBar className="header" position="static" elevation={0}>
        {!isDesktopXS && (
          <Toolbar className="header__toolbar header__toolbar__mobile-lang-select">
            <LangSelector
              changeLang={changeLang}
              getCurrentLang={getCurrentLang}
              langDict={langDict}
              langSelectorAriaLabel={translateCommon(
                'header.accessibility.langSelectorAriaLabel',
              )}
            />
          </Toolbar>
        )}
        <SessionState />
        <Toolbar className="header__toolbar header__toolbar__logo-and-lang">
          <div className="header__logo">
            <Link to={logoRedirectURL}>
              <OPHLogoViewer
                className="header__logo__logo"
                alt={translateCommon('ophLogoToFrontPageAlt')}
                currentLang={getCurrentLang()}
              />
            </Link>
          </div>
          <span className="header__product-name">YKI</span>
          <div className="header__language-select">
            {isDesktopXS && (
              <LangSelector
                changeLang={changeLang}
                getCurrentLang={getCurrentLang}
                langDict={langDict}
                langSelectorAriaLabel={translateCommon(
                  'header.accessibility.langSelectorAriaLabel',
                )}
              />
            )}
          </div>
        </Toolbar>
        <div className="header__nav">
          <PublicNavigationLinks />
        </div>
      </AppBar>
      <CookieBanner
        title={t('title')}
        buttonText={t('buttonText')}
        cookieTag="cookie-consent-yki"
        buttonAriaLabel={t('buttonAriaLabel')}
        path="/yki"
      >
        <Text data-testid="cookie-banner-description">{t('description')}</Text>
      </CookieBanner>
    </>
  );
};
