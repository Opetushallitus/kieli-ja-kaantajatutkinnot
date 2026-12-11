import { AxiosResponse } from 'axios';
import { call, put, select, takeLatest } from 'redux-saga/effects';

import axiosInstance from 'configs/axios';
import { translateOutsideComponent } from 'configs/i18n';
import { APIEndpoints } from 'enums/api';
import {
  acceptKoskiEducations,
  getKoskiEducations,
  rejectKoskiEducations,
} from 'features/registration/redux/reducers/publicEducation';
import { setPublicFreeRegistration } from 'features/registration/redux/reducers/publicFreeRegistration';
import { RegistrationState } from 'features/registration/redux/reducers/registration';
import { registrationSelector } from 'features/registration/redux/selectors/registration';
import { PublicEducationResponse } from 'interfaces/publicEducation';
import { setAPIError } from 'redux/reducers/APIError';
import { SerializationUtils } from 'utils/serialization';

function* getKoskiEducationsSaga() {
  const t = translateOutsideComponent();
  try {
    const { registration }: RegistrationState =
      yield select(registrationSelector);
    const response: AxiosResponse<PublicEducationResponse> = yield call(
      axiosInstance.get,
      APIEndpoints.PublicKoskiEducationsV2.replace(
        /:examSessionId/,
        `${registration.examSessionId}`,
      ).replace(/:registrationId/, `${registration.id}`),
    );
    const { educations, usedFreeRegistrations } = response.data;
    const freeRegistrationBases = educations.map(
      SerializationUtils.mapKoskiEducationToFreeRegistrationBasis,
    );
    yield put(acceptKoskiEducations(freeRegistrationBases));
    const selectedBasis = freeRegistrationBases.find((v) => v);
    yield put(
      setPublicFreeRegistration({
        basis: selectedBasis
          ? { educationType: selectedBasis, source: 'KOSKI' }
          : undefined,
        attemptsUsed: usedFreeRegistrations,
      }),
    );
  } catch (error) {
    yield put(rejectKoskiEducations());
    yield put(setAPIError(t('yki.common.error')));
  }
}

export function* watchGetKoskiEducations() {
  yield takeLatest(getKoskiEducations.type, getKoskiEducationsSaga);
}
