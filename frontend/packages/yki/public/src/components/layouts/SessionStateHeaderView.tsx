import {
  LogoutOutlined as LogoutIcon,
  AccountCircleOutlined as PersonIcon,
} from '@mui/icons-material';
import Button from '@mui/material/Button';
import { FC } from 'react';
import { Link } from 'react-router';
import { Color, Severity, Variant } from 'shared/enums';
import { useDialog, useWindowProperties } from 'shared/hooks';

import { Text } from 'components/Text';
import { useCommonTranslation } from 'configs/i18n';

interface SessionStateHeaderViewProps {
  userName: string;
  logoutURL: string;
  openRegistrationsCount: number;
  // Path to the first open registration. The open registrations are not shown without it.
  continueRegistrationPath?: string;
}

const OpenRegistrationsContent = ({
  count,
  continueRegistrationPath,
}: {
  count: number;
  continueRegistrationPath: string;
}) => {
  const translateCommon = useCommonTranslation();

  return (
    <>
      <Text>
        {translateCommon('header.sessionState.activeRegistrations', {
          count,
        })}
      </Text>
      <Link to={continueRegistrationPath}>
        {translateCommon('header.sessionState.continueToRegistration')}
      </Link>
    </>
  );
};

const LogoutDialogContents = () => {
  const translateCommon = useCommonTranslation();

  return (
    <Text>
      {translateCommon('header.sessionState.logOutDialog.description1')}
      <br />
      {translateCommon('header.sessionState.logOutDialog.description2')}
    </Text>
  );
};

export const SessionStateHeaderView: FC<SessionStateHeaderViewProps> = ({
  userName,
  logoutURL,
  openRegistrationsCount,
  continueRegistrationPath,
}) => {
  const translateCommon = useCommonTranslation();
  const { isPhone } = useWindowProperties();
  const { showDialog } = useDialog();

  const handleLogout = () => {
    showDialog({
      severity: Severity.Info,
      title: translateCommon('header.sessionState.logOutDialog.title'),
      content: <LogoutDialogContents />,
      actions: [
        {
          title: translateCommon(
            'header.sessionState.logOutDialog.confirmButton',
          ),
          variant: Variant.Outlined,
          action: () => (document.location = logoutURL),
        },
        {
          title: translateCommon(
            'header.sessionState.logOutDialog.cancelButton',
          ),
          variant: Variant.Contained,
        },
      ],
    });
  };

  if (isPhone) {
    return (
      <div className={'session-header rows gapped-xs'}>
        <div className="session-header__user-details rows gapped-xs">
          <Text className="columns gapped-xxs">
            <PersonIcon className="session-header__user-icon" />
            {userName}
          </Text>
          <Button
            className="session-header__logout-button"
            color={Color.Secondary}
            variant={Variant.Outlined}
            onClick={handleLogout}
          >
            <LogoutIcon color={Color.Secondary} />
            {translateCommon('header.sessionState.logOut')}
          </Button>
        </div>
        {continueRegistrationPath && (
          <div className="session-header__open-registrations rows">
            <OpenRegistrationsContent
              count={openRegistrationsCount}
              continueRegistrationPath={continueRegistrationPath}
            />
          </div>
        )}
      </div>
    );
  } else {
    return (
      <div className="session-header columns gapped">
        {continueRegistrationPath && (
          <div className="session-header__open-registrations columns gapped-xxs">
            <OpenRegistrationsContent
              count={openRegistrationsCount}
              continueRegistrationPath={continueRegistrationPath}
            />
          </div>
        )}
        <Text className="columns gapped-xxs session-header__user-details">
          <PersonIcon className="session-header__user-icon" />
          {userName}
        </Text>
        <Button
          className="session-header__logout-button"
          color={Color.Secondary}
          variant={Variant.Outlined}
          onClick={handleLogout}
        >
          <LogoutIcon />
          {translateCommon('header.sessionState.logOut')}
        </Button>
      </div>
    );
  }
};
