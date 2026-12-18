import { CircularProgress, Typography } from '@mui/material';
import { OphButton } from '@opetushallitus/oph-design-system';
import dayjs, { Dayjs } from 'dayjs';
import { SyntheticEvent, useEffect, useMemo, useState } from 'react';
import {
  CustomDatePicker,
  LabeledMultipleCheckboxDropdown,
} from 'shared/components';
import {
  APIResponseStatus,
  Severity,
  TextFieldVariant,
  Variant,
} from 'shared/enums';
import { useToast } from 'shared/hooks';
import { ComboBoxOption } from 'shared/interfaces';

import { usePublicTranslation } from 'configs/i18n';
import { useAppDispatch, useAppSelector } from 'configs/redux';
import { APIEndpoints } from 'enums/api';
import { loadClerkOrganizerRegistry } from 'redux/reducers/clerkOrganizer';
import { clerkOrganizersSelector } from 'redux/selectors/clerkOrganizers';
import { SerializationUtils } from 'utils/serialization';

export const ClerkPaymentReport = () => {
  const { t } = usePublicTranslation({
    keyPrefix: 'yki.component.clerkPaymentReport',
  });
  const { showToast } = useToast();
  const dispatch = useAppDispatch();
  const { organizerRegistry, organizerRegistryStatus } = useAppSelector(
    clerkOrganizersSelector,
  );

  const [from, setFrom] = useState<Dayjs | null>(
    dayjs().subtract(1, 'month').startOf('month'),
  );
  const [to, setTo] = useState<Dayjs | null>(
    dayjs().subtract(1, 'month').endOf('month'),
  );
  const [organizers, setOrganizers] = useState<ComboBoxOption[]>([]);
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    if (organizerRegistryStatus === APIResponseStatus.NotStarted) {
      dispatch(loadClerkOrganizerRegistry());
    }
  }, [dispatch, organizerRegistryStatus]);

  const organizerOptions = useMemo(
    () =>
      organizerRegistry
        .map((entry) => ({
          label: entry.organization?.nimi?.fi ?? '',
          value: entry.organizer.oid,
        }))
        .filter((option) => option.label)
        .sort((a, b) => a.label.localeCompare(b.label)),
    [organizerRegistry],
  );

  const isValid =
    from && to && from.isValid() && to.isValid() && !to.isBefore(from, 'day');

  const handleDownload = async () => {
    if (!isValid) return;
    setLoading(true);
    try {
      const params = SerializationUtils.serializeClerkPaymentReportExportParams(
        {
          from: from.format('YYYY-MM-DD'),
          to: to.format('YYYY-MM-DD'),
          organizers: organizers.map(({ value }) => value),
        },
      );
      const url = `${APIEndpoints.ClerkPaymentReportExcel}?${params.toString()}`;
      const response = await fetch(url, {
        credentials: 'include',
        redirect: 'manual',
      });
      if (!response.ok) {
        showToast({
          severity: Severity.Error,
          description: t('toasts.downloadError'),
        });

        return;
      }
      const blob = await response.blob();
      const downloadUrl = window.URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = downloadUrl;
      a.download = `YKI_tutkintomaksut_${from.format('YYYY-MM-DD')}_${to.format(
        'YYYY-MM-DD',
      )}.xlsx`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      window.URL.revokeObjectURL(downloadUrl);
    } catch {
      showToast({
        severity: Severity.Error,
        description: t('toasts.downloadError'),
      });
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="rows gapped">
      <Typography variant="h3">{t('title')}</Typography>
      <Typography>{t('description')}</Typography>
      <div className="clerk-payment-report-page__filters rows gapped">
        <div className="columns gapped" style={{ alignItems: 'flex-end' }}>
          <div className="rows gapped-xxs">
            <label>{t('from')}</label>
            <div style={{ maxWidth: '180px' }}>
              <CustomDatePicker value={from} setValue={setFrom} />
            </div>
          </div>
          <Typography style={{ paddingBottom: '8px' }}>—</Typography>
          <div className="rows gapped-xxs">
            <label>{t('to')}</label>
            <div style={{ maxWidth: '180px' }}>
              <CustomDatePicker value={to} setValue={setTo} />
            </div>
          </div>
        </div>
        <div className="clerk-payment-report-page__organizer">
          <LabeledMultipleCheckboxDropdown
            id="payment-report-filter-organizer"
            label={t('organizer')}
            variant={TextFieldVariant.Outlined}
            values={organizerOptions}
            value={organizers}
            sx={{ '& .MuiChip-label': { fontSize: '16px' } }}
            onChange={(_: SyntheticEvent, newValue: ComboBoxOption[]) =>
              setOrganizers(newValue)
            }
          />
        </div>
      </div>
      <div>
        <OphButton
          color="primary"
          variant={Variant.Contained}
          disabled={!isValid || loading}
          onClick={handleDownload}
        >
          {loading && (
            <CircularProgress size={20} color="inherit" sx={{ mr: 1 }} />
          )}
          {t('download')}
        </OphButton>
      </div>
    </div>
  );
};
