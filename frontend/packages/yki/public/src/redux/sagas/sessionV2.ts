import { call, put, takeLatest } from '@redux-saga/core/effects';
import { AxiosResponse } from 'axios';

import axiosInstance from 'configs/axios';
import { APIEndpoints } from 'enums/api';
import { SessionV2Response } from 'interfaces/session';
import {
  acceptSessionV2,
  loadSessionV2,
  rejectSessionV2,
} from 'redux/reducers/sessionV2';

function* loadSessionV2Saga() {
  try {
    const response: AxiosResponse<SessionV2Response> = yield call(
      axiosInstance.get,
      APIEndpoints.SessionV2,
    );
    yield put(acceptSessionV2(response.data));
  } catch (error) {
    yield put(rejectSessionV2());
  }
}

export function* watchSessionV2() {
  yield takeLatest(loadSessionV2.type, loadSessionV2Saga);
}
