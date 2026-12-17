import {
  Checkbox,
  FormControl,
  FormControlLabel,
  Radio,
  RadioGroup,
} from '@mui/material';
import { OphLink, OphRadioGroup } from '@opetushallitus/oph-design-system';
import { ChangeEvent, useEffect } from 'react';
import { Trans } from 'react-i18next';
import { APIResponseStatus, Color } from 'shared/enums';
import { useWindowProperties } from 'shared/hooks';
import { DateUtils } from 'shared/utils';

import { ExamFee } from 'components/registration/steps/register/ExamFee';
import { H2, H3, Label, Text } from 'components/Text';
import {
  getCurrentLang,
  useCommonTranslation,
  usePublicTranslation,
} from 'configs/i18n';
import { useAppDispatch, useAppSelector } from 'configs/redux';
import {
  CertificateLanguage,
  ExamLanguage,
  ExamLevel,
  InstructionLanguage,
} from 'enums/app';
import { useIntegrationAssistance } from 'hooks/useIntegrationAssistance';
import { usePublicRegistrationErrors } from 'hooks/usePublicRegistrationErrors';
import { ExamSession } from 'interfaces/examSessions';
import {
  PersonFillOutDetails,
  RegistrationCheckboxDetails,
} from 'interfaces/publicRegistration';
import { getKoskiEducations } from 'redux/reducers/publicEducation';
import { setPublicFreeRegistration } from 'redux/reducers/publicFreeRegistration';
import { checkIntegrationAssistance } from 'redux/reducers/publicIntegrationAssistance';
import { updatePublicRegistration } from 'redux/reducers/registration';
import { examSessionSelector } from 'redux/selectors/examSession';
import { publicEducationSelector } from 'redux/selectors/publicEducation';
import { publicFreeRegistrationSelector } from 'redux/selectors/publicFreeRegistration';
import { publicIntegrationAssistanceSelector } from 'redux/selectors/publicIntegrationAssistance';
import { registrationSelector } from 'redux/selectors/registration';
import { sessionSelector } from 'redux/selectors/session';
import { ExamSessionUtils } from 'utils/examSession';

const ErrorLabelStyles = {
  '&.Mui-error .MuiFormControlLabel-label': {
    color: 'error.main',
  },
};

const FreeOtherPartialExamTerms = ({
  examSession,
}: {
  examSession: ExamSession;
}) => {
  const { t } = usePublicTranslation({
    keyPrefix: 'yki.component.registration.registrationDetails',
  });
  const { isFirstPartialExam, otherPartialExamType } =
    useIntegrationAssistance();

  if (!isFirstPartialExam) {
    return null;
  }

  return (
    <>
      <li>
        {t('termsAndConditions.itemFreeOtherPartialExam', {
          date: DateUtils.formatOptionalDate(examSession.session_date, 'l'),
          languageAndLevel: ExamSessionUtils.languageAndLevelText(examSession),
          partialExam: ExamSessionUtils.getPartialExamTypeText(
            examSession.type,
            otherPartialExamType,
          )?.toLocaleLowerCase(),
          organizer: ExamSessionUtils.getLocationInfo(
            examSession,
            getCurrentLang(),
          ).name,
          // React escapes the text, so an organizer name such as "A & B" is shown as it is.
          interpolation: { escapeValue: false },
        })}
      </li>
      <li>{t('termsAndConditions.itemFreeNoOtherPartialExams')}</li>
    </>
  );
};

export const CommonRegistrationDetails = () => {
  const { t } = usePublicTranslation({
    keyPrefix: 'yki.component.registration.registrationDetails',
  });
  const translateCommon = useCommonTranslation();
  const { isPhone } = useWindowProperties();

  const { loggedInSession } = useAppSelector(sessionSelector);
  const { status: publicEducationStatus } = useAppSelector(
    publicEducationSelector,
  );
  const { basis, attemptsUsed, isFree } = useAppSelector(
    publicFreeRegistrationSelector,
  );
  const { isFree: isIntegrationAssistanceFree } = useIntegrationAssistance();
  const { showErrors, registration } = useAppSelector(registrationSelector);
  const examSession = useAppSelector(examSessionSelector)
    .examSession as ExamSession;
  const { language_code, level_code } = examSession;

  const dispatch = useAppDispatch();
  const handleCheckboxClick = (
    fieldName: keyof RegistrationCheckboxDetails,
  ) => {
    dispatch(
      updatePublicRegistration({
        [fieldName]: !registration[fieldName],
      }),
    );
  };
  const handleChange = (fieldname: keyof PersonFillOutDetails) => {
    return (event: ChangeEvent<HTMLInputElement>) => {
      dispatch(updatePublicRegistration({ [fieldname]: event.target.value }));
    };
  };

  const hideInstructionLanguageSelection =
    language_code === ExamLanguage.FIN ||
    language_code === ExamLanguage.SWE ||
    (language_code === ExamLanguage.ENG && level_code !== ExamLevel.PERUS);

  const shouldGetKoskiEducations = ExamSessionUtils.freeRegistrationPossible(
    examSession,
    loggedInSession,
  );
  const showExamFeeSection = shouldGetKoskiEducations;
  const shouldCheckIntegrationAssistance =
    ExamSessionUtils.integrationAssistancePossible(
      examSession,
      loggedInSession,
    );
  const {
    status: integrationAssistanceStatus,
    registrationId: integrationAssistanceRegistrationId,
  } = useAppSelector(publicIntegrationAssistanceSelector);
  useEffect(() => {
    if (hideInstructionLanguageSelection) {
      const instructionLanguage =
        language_code === ExamLanguage.SWE
          ? InstructionLanguage.SV
          : InstructionLanguage.FI;
      dispatch(updatePublicRegistration({ instructionLanguage }));
    }
  }, [dispatch, hideInstructionLanguageSelection, language_code]);

  useEffect(() => {
    if (shouldGetKoskiEducations) {
      if (publicEducationStatus === APIResponseStatus.NotStarted) {
        dispatch(getKoskiEducations());
      } else if (
        publicEducationStatus === APIResponseStatus.Success &&
        attemptsUsed !== undefined
      ) {
        const freeAttemptsLeft = 3 - attemptsUsed;
        if (freeAttemptsLeft > 0) {
          if (basis?.source === 'KOSKI') {
            dispatch(setPublicFreeRegistration({ isFree: 'YES' }));
          }
        } else {
          dispatch(setPublicFreeRegistration({ isFree: 'NO' }));
        }
      }
    }
  }, [
    dispatch,
    shouldGetKoskiEducations,
    publicEducationStatus,
    basis?.source,
    attemptsUsed,
  ]);

  useEffect(() => {
    if (
      shouldCheckIntegrationAssistance &&
      registration.id &&
      (integrationAssistanceStatus === APIResponseStatus.NotStarted ||
        integrationAssistanceRegistrationId !== registration.id)
    ) {
      dispatch(checkIntegrationAssistance(registration.id));
    }
  }, [
    dispatch,
    shouldCheckIntegrationAssistance,
    registration.id,
    integrationAssistanceStatus,
    integrationAssistanceRegistrationId,
  ]);

  const getRegistrationErrors = usePublicRegistrationErrors(true);
  const registrationErrors = getRegistrationErrors();

  return (
    <>
      {hideInstructionLanguageSelection ? null : (
        <fieldset className="registration-details__radio-group">
          <legend>
            <Label>{t('instructionLanguage')}</Label>
          </legend>
          <FormControl
            error={showErrors && !!registrationErrors['instructionLanguage']}
          >
            <RadioGroup
              row={!isPhone}
              onChange={handleChange('instructionLanguage')}
            >
              <FormControlLabel
                className="radio-group-label"
                value={InstructionLanguage.FI}
                control={<Radio />}
                label={translateCommon('languages.fin')}
                sx={ErrorLabelStyles}
              />
              <FormControlLabel
                className="radio-group-label"
                value={InstructionLanguage.SV}
                control={<Radio />}
                label={translateCommon('languages.swe')}
                sx={ErrorLabelStyles}
              />
            </RadioGroup>
          </FormControl>
        </fieldset>
      )}
      <H2 className="public-registration__grid__form-container__certificate">
        {t('certificate.title')}
      </H2>
      <Text>{t('certificate.part1')}</Text>
      <Text>{t('certificate.part2')}</Text>
      <Text>{t('certificate.part3')}</Text>
      <Text>
        {t('certificate.furtherDetails.text')}{' '}
        <OphLink href={t('certificate.furtherDetails.url')} target="_blank">
          {t('certificate.furtherDetails.label')}
        </OphLink>
      </Text>
      <fieldset className="registration-details__radio-group">
        <legend>
          <Label id="certificate-language-label">
            {t('certificateLanguage')}
          </Label>
        </legend>
        <FormControl
          error={showErrors && !!registrationErrors['certificateLanguage']}
        >
          <OphRadioGroup
            labelId="certificate-language-label"
            row={!isPhone}
            onChange={handleChange('certificateLanguage')}
            error={showErrors && !!registrationErrors['certificateLanguage']}
            formControlLabelProps={{ sx: ErrorLabelStyles }}
            sx={{ marginTop: '8px' }}
            options={[
              {
                value: CertificateLanguage.FI,
                label: translateCommon('languages.fin'),
              },
              {
                value: CertificateLanguage.SV,
                label: translateCommon('languages.swe'),
              },
              {
                value: CertificateLanguage.EN,
                label: translateCommon('languages.eng'),
              },
            ]}
          />
        </FormControl>
      </fieldset>
      {showExamFeeSection && <ExamFee />}
      <H2 className="public-registration__grid__form-container__terms-and-conditions">
        {t('termsAndConditions.title')}
      </H2>
      <H3>
        {isFree === 'YES'
          ? t('termsAndConditions.subTitleFree')
          : t('termsAndConditions.subTitle')}
      </H3>
      <div>
        <Text component="div">
          {isFree === 'YES'
            ? t('termsAndConditions.description1Free')
            : t('termsAndConditions.description1')}
          <br />
          <ul>
            <li>{t('termsAndConditions.item1')}</li>
            <li>
              {isFree === 'YES'
                ? t('termsAndConditions.item2Free')
                : t('termsAndConditions.item2')}
            </li>
            <li>{t('termsAndConditions.item3')}</li>
            <li>
              {isFree === 'YES'
                ? t('termsAndConditions.item4Free')
                : t('termsAndConditions.item4')}
            </li>
            <li>
              {isFree === 'YES'
                ? t('termsAndConditions.item5Free')
                : t('termsAndConditions.item5')}
            </li>
            <li>{t('termsAndConditions.item6')}</li>
            {isFree === 'YES' ? (
              <>
                <li>{t('termsAndConditions.item7Free')}</li>
                <li>
                  {isIntegrationAssistanceFree
                    ? t('termsAndConditions.item8FreeOnce')
                    : t('termsAndConditions.item8Free')}
                </li>
                <FreeOtherPartialExamTerms examSession={examSession} />
              </>
            ) : (
              <>
                <li>
                  <Trans
                    t={t}
                    i18nKey="termsAndConditions.item7"
                    components={{
                      InstructionsLink: (
                        <OphLink
                          href={t('termsAndConditions.item7Link')}
                          target="_blank"
                        >
                          {t('termsAndConditions.item7LinkText')}
                        </OphLink>
                      ),
                    }}
                  />
                </li>
                <li>{t('termsAndConditions.item8')}</li>
              </>
            )}
          </ul>
          {isFree === 'YES' && (
            <>
              {t('termsAndConditions.description2')}:{' '}
              <div
                className="columns gapped-xxs"
                style={{ display: 'inline-flex' }}
              >
                <OphLink href={t('termsAndConditions.link')} target="_blank">
                  {t('termsAndConditions.linkText')}
                </OphLink>
              </div>
              <br />
            </>
          )}
          <p>
            <b>
              {isFree === 'YES'
                ? t('termsAndConditions.description3Free')
                : t('termsAndConditions.description3')}
            </b>
          </p>
        </Text>
        <FormControl
          error={showErrors && !!registrationErrors['termsAndConditionsAgreed']}
        >
          <FormControlLabel
            control={
              <Checkbox
                onClick={() => handleCheckboxClick('termsAndConditionsAgreed')}
                color={Color.Secondary}
                checked={registration.termsAndConditionsAgreed}
              />
            }
            label={
              isFree === 'YES'
                ? t('termsAndConditions.labelFree')
                : t('termsAndConditions.label')
            }
            sx={ErrorLabelStyles}
          />
        </FormControl>
      </div>
      <H3>{translateCommon('privacyStatement.title')}</H3>
      <div>
        <Text>
          {translateCommon('privacyStatement.description')}
          <br />
          {translateCommon('privacyStatement.readConditions')}
        </Text>
        <div className="columns gapped-xxs">
          <OphLink
            href={translateCommon('privacyStatement.link.url')}
            target="_blank"
          >
            {translateCommon('privacyStatement.link.label')}
          </OphLink>
        </div>
      </div>
      <FormControl
        error={
          showErrors && !!registrationErrors['privacyStatementConfirmation']
        }
      >
        <FormControlLabel
          control={
            <Checkbox
              onClick={() =>
                handleCheckboxClick('privacyStatementConfirmation')
              }
              color={Color.Secondary}
              checked={registration.privacyStatementConfirmation}
            />
          }
          label={translateCommon('privacyStatement.grantApproval')}
          sx={ErrorLabelStyles}
        />
      </FormControl>
    </>
  );
};
