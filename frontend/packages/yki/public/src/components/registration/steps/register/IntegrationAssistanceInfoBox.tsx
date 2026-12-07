import InfoFilledIcon from '@mui/icons-material/Info';
import { Container } from '@mui/material';
import { Color } from 'shared/enums';

import { Text } from 'components/Text';
import { usePublicTranslation } from 'configs/i18n';
import { useIntegrationAssistance } from 'hooks/useIntegrationAssistance';

export const IntegrationAssistanceInfoBox = () => {
  const { t } = usePublicTranslation({
    keyPrefix: 'yki.component.registration.registrationDetails.freeOnce',
  });
  const { isFree, isFirstPartialExam } = useIntegrationAssistance();

  // Nothing about free registration is shown before the right to it is confirmed.
  if (!isFree) {
    return null;
  }

  return (
    <Container className="public-registration__info-box columns gapped-sm">
      <InfoFilledIcon color={Color.Secondary} />
      <Text>
        {t('description')}
        {isFirstPartialExam && (
          <>
            <br />
            {t('otherPartialExam')}
          </>
        )}
      </Text>
    </Container>
  );
};
