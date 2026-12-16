import { call, put, select, takeLatest } from '@redux-saga/core/effects';
import { PayloadAction } from '@reduxjs/toolkit';
import { AxiosResponse } from 'axios';

import axiosInstance from 'configs/axios';
import { translateOutsideComponent } from 'configs/i18n';
import { APIEndpoints } from 'enums/api';
import {
  EvaluationPeriodResponse,
  EvaluationPeriodsResponse,
} from 'interfaces/evaluationPeriod';
import { setAPIError } from 'redux/reducers/APIError';
import {
  loadEvaluationPeriod,
  rejectEvaluationPeriod,
  storeEvaluationPeriod,
} from 'redux/reducers/evaluationOrder';
import {
  loadEvaluationPeriods,
  rejectEvaluationPeriods,
  storeEvaluationPeriods,
} from 'redux/reducers/evaluationPeriods';
import { isV2EnabledSelector } from 'redux/selectors/featureFlags';
import { SerializationUtils } from 'utils/serialization';

function* loadEvaluationPeriodSaga(action: PayloadAction<number>) {
  try {
    if (isNaN(action.payload)) {
      throw new Error('Incorrect evaluation period id: ' + action.payload);
    }
    const isV2Enabled: boolean = yield select(isV2EnabledSelector);
    const response: AxiosResponse<EvaluationPeriodResponse> = yield call(
      axiosInstance.get,
      (isV2Enabled
        ? APIEndpoints.EvaluationV2
        : APIEndpoints.Evaluation
      ).replace(/:evaluationId/, `${action.payload}`),
    );

    yield put(
      storeEvaluationPeriod(
        SerializationUtils.deserializeEvaluationPeriodResponse(response.data),
      ),
    );
  } catch (error) {
    yield put(rejectEvaluationPeriod());
  }
}

function* loadEvaluationPeriodsSaga() {
  const t = translateOutsideComponent();
  try {
    const isV2Enabled: boolean = yield select(isV2EnabledSelector);
    const response: AxiosResponse<EvaluationPeriodsResponse> = yield call(
      axiosInstance.get,
      isV2Enabled ? APIEndpoints.EvaluationsV2 : APIEndpoints.Evaluations,
    );

    yield put(
      storeEvaluationPeriods(
        SerializationUtils.deserializeEvaluationPeriodsResponse(response.data),
      ),
    );
  } catch (error) {
    yield put(rejectEvaluationPeriods());
    yield put(setAPIError(t('yki.common.error')));
  }
}

export function* watchEvaluationPeriods() {
  yield takeLatest(loadEvaluationPeriods.type, loadEvaluationPeriodsSaga);
  yield takeLatest(loadEvaluationPeriod.type, loadEvaluationPeriodSaga);
}
