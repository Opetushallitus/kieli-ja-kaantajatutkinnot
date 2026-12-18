import { PayloadAction } from '@reduxjs/toolkit';
import { AxiosError, AxiosResponse } from 'axios';
import { call, put, takeLatest } from 'redux-saga/effects';

import axiosInstance from 'configs/axios';
import { translateOutsideComponent } from 'configs/i18n';
import { APIEndpoints } from 'enums/api';
import {
  ClerkExamSessionResponse,
  ClerkExamSessionSummary,
} from 'interfaces/clerkExamSession';
import { setAPIError } from 'redux/reducers/APIError';
import {
  acceptCancelRegistration,
  acceptCreateExamSession,
  acceptRelocateRegistration,
  acceptSaveExamSession,
  cancelOrganizerRegistration,
  cancelRegistration,
  ClerkExamSessionCreateForm,
  ClerkExamSessionEditForm,
  createExamSession,
  createOrganizerExamSession,
  loadClerkExamSessionDetails,
  loadOrganizerExamSessionDetails,
  loadRelocateExamSessions,
  rejectCancelRegistration,
  rejectCreateExamSession,
  rejectExamSessionDetails,
  rejectRelocateExamSessions,
  rejectRelocateRegistration,
  rejectSaveExamSession,
  relocateRegistration,
  saveExamSession,
  saveOrganizerExamSession,
  storeExamSessionDetails,
  storeRelocateExamSessions,
} from 'redux/reducers/clerkExamSession';
import { NotifierUtils } from 'utils/notifier';
import { SerializationUtils } from 'utils/serialization';

function* loadOrganizerExamSessionDetailsSaga(
  action: PayloadAction<{ oid: string; examSessionId: number }>,
) {
  try {
    const { oid, examSessionId } = action.payload;
    const response: AxiosResponse<ClerkExamSessionResponse> = yield call(
      axiosInstance.get,
      `${APIEndpoints.OrganizerExamSession.replace(
        ':oid',
        oid,
      )}/${examSessionId}`,
    );
    const clerkExamSession =
      SerializationUtils.deserializeClerkExamSessionResponse(response.data);

    yield put(storeExamSessionDetails(clerkExamSession));
  } catch (error) {
    yield put(rejectExamSessionDetails());
  }
}

function* loadClerkExamSessionDetailsSaga(action: PayloadAction<string>) {
  try {
    const response: AxiosResponse<ClerkExamSessionResponse> = yield call(
      axiosInstance.get,
      APIEndpoints.ClerkExamSession.replace(/:id$/, action.payload),
    );
    const clerkExamSession =
      SerializationUtils.deserializeClerkExamSessionResponse(response.data);

    yield put(storeExamSessionDetails(clerkExamSession));
  } catch (error) {
    yield put(rejectExamSessionDetails());
  }
}

function* saveOrganizerExamSessionSaga(
  action: PayloadAction<{
    examSessionId: number;
    form: ClerkExamSessionEditForm;
    oid: string;
  }>,
) {
  const t = translateOutsideComponent();
  const { oid, examSessionId, form } = action.payload;
  try {
    const response: AxiosResponse<ClerkExamSessionResponse> = yield call(
      axiosInstance.put,
      `${APIEndpoints.OrganizerExamSession.replace(
        ':oid',
        oid,
      )}/${examSessionId}`,
      {
        language: form.language,
        level: form.level,
        maxParticipantsTotal: Number(form.maxParticipantsTotal),
        maxParticipantsReadListen:
          Number(form.maxParticipantsReadListen) || null,
        maxParticipantsSpeakWrite:
          Number(form.maxParticipantsSpeakWrite) || null,
        location: form.location,
        contactName: form.contactName,
        contactEmail: form.contactEmail,
        contactPhoneNumber: form.contactPhoneNumber,
        startTimeReadListen: form.startTimeReadListen || null,
        startTimeSpeakWrite: form.startTimeSpeakWrite || null,
        officeOid: form.officeOid,
      },
    );
    const clerkExamSession =
      SerializationUtils.deserializeClerkExamSessionResponse(response.data);

    yield put(acceptSaveExamSession(clerkExamSession));
  } catch (error) {
    yield put(rejectSaveExamSession());

    const errorMessage = NotifierUtils.getAPIErrorMessage(
      error as AxiosError,
      t('yki.common.errors.savingExamSessionFailed'),
    );
    yield put(setAPIError(errorMessage));
  }
}

function* saveExamSessionSaga(
  action: PayloadAction<{
    examSessionId: number;
    form: ClerkExamSessionEditForm;
  }>,
) {
  const t = translateOutsideComponent();
  const { examSessionId, form } = action.payload;
  try {
    const response: AxiosResponse<ClerkExamSessionResponse> = yield call(
      axiosInstance.put,
      APIEndpoints.ClerkExamSession.replace(/:id$/, `${examSessionId}`),
      {
        language: form.language,
        level: form.level,
        maxParticipantsTotal: Number(form.maxParticipantsTotal),
        maxParticipantsReadListen:
          Number(form.maxParticipantsReadListen) || null,
        maxParticipantsSpeakWrite:
          Number(form.maxParticipantsSpeakWrite) || null,
        location: form.location,
        contactName: form.contactName,
        contactEmail: form.contactEmail,
        contactPhoneNumber: form.contactPhoneNumber,
        startTimeReadListen: form.startTimeReadListen || null,
        startTimeSpeakWrite: form.startTimeSpeakWrite || null,
        officeOid: form.officeOid,
      },
    );
    const clerkExamSession =
      SerializationUtils.deserializeClerkExamSessionResponse(response.data);

    yield put(acceptSaveExamSession(clerkExamSession));
  } catch (error) {
    yield put(rejectSaveExamSession());

    const errorMessage = NotifierUtils.getAPIErrorMessage(
      error as AxiosError,
      t('yki.common.errors.savingExamSessionFailed'),
    );
    yield put(setAPIError(errorMessage));
  }
}

function* loadRelocateExamSessionsSaga(
  action: PayloadAction<{ language: string; level: string }>,
) {
  try {
    const { language, level } = action.payload;
    const response: AxiosResponse<ClerkExamSessionSummary[]> = yield call(
      axiosInstance.get,
      APIEndpoints.ClerkExamSessionSummaries,
      { params: { language, level } },
    );

    yield put(storeRelocateExamSessions(response.data));
  } catch (error) {
    yield put(rejectRelocateExamSessions());
  }
}

function* relocateRegistrationSaga(
  action: PayloadAction<{
    registrationId: number;
    targetExamSessionId: number;
    currentExamSessionId: number;
  }>,
) {
  const { registrationId, targetExamSessionId, currentExamSessionId } =
    action.payload;
  try {
    yield call(
      axiosInstance.put,
      APIEndpoints.ClerkRegistrationMove.replace(
        ':registrationId',
        String(registrationId),
      ).replace(':targetExamSessionId', String(targetExamSessionId)),
    );

    yield put(acceptRelocateRegistration());
    yield put(loadClerkExamSessionDetails(currentExamSessionId));
  } catch (error) {
    yield put(rejectRelocateRegistration());
  }
}

function* cancelOrganizerRegistrationSaga(
  action: PayloadAction<{
    registrationId: number;
    currentExamSessionId: number;
    organizerOid: string;
  }>,
) {
  const { registrationId, currentExamSessionId, organizerOid } = action.payload;
  try {
    yield call(
      axiosInstance.delete,
      APIEndpoints.OrganizerRegistrationCancel.replace(
        ':oid',
        organizerOid,
      ).replace(':registrationId', String(registrationId)),
    );

    yield put(acceptCancelRegistration());
    yield put(
      loadOrganizerExamSessionDetails({
        oid: organizerOid,
        examSessionId: currentExamSessionId,
      }),
    );
  } catch (error) {
    yield put(rejectCancelRegistration());
  }
}

function* cancelRegistrationSaga(
  action: PayloadAction<{
    registrationId: number;
    currentExamSessionId: number;
  }>,
) {
  const { registrationId, currentExamSessionId } = action.payload;
  try {
    yield call(
      axiosInstance.delete,
      APIEndpoints.ClerkRegistrationCancel.replace(
        ':registrationId',
        String(registrationId),
      ),
    );

    yield put(acceptCancelRegistration());
    yield put(loadClerkExamSessionDetails(currentExamSessionId));
  } catch (error) {
    yield put(rejectCancelRegistration());
  }
}

function* createOrganizerExamSessionSaga(
  action: PayloadAction<ClerkExamSessionCreateForm>,
) {
  const t = translateOutsideComponent();
  const form = action.payload;
  try {
    yield call(
      axiosInstance.post,
      APIEndpoints.OrganizerExamSession.replace(':oid', form.organizerOid),
      {
        organizerOid: form.organizerOid,
        examDateId: Number(form.examDateId),
        language: form.language,
        level: form.level,
        type: form.type,
        maxParticipantsTotal: Number(form.maxParticipantsTotal),
        maxParticipantsReadListen:
          Number(form.maxParticipantsReadListen) || null,
        maxParticipantsSpeakWrite:
          Number(form.maxParticipantsSpeakWrite) || null,
        startTimeReadListen: form.startTimeReadListen || null,
        startTimeSpeakWrite: form.startTimeSpeakWrite || null,
        location: form.location,
        contactName: form.contactName,
        contactEmail: form.contactEmail,
        contactPhoneNumber: form.contactPhoneNumber,
        officeOid: form.officeOid,
      },
    );

    yield put(acceptCreateExamSession());
  } catch (error) {
    yield put(rejectCreateExamSession());

    const errorMessage = NotifierUtils.getAPIErrorMessage(
      error as AxiosError,
      t('yki.common.errors.savingExamSessionFailed'),
    );
    yield put(setAPIError(errorMessage));
  }
}

function* createExamSessionSaga(
  action: PayloadAction<ClerkExamSessionCreateForm>,
) {
  const t = translateOutsideComponent();
  const form = action.payload;
  try {
    yield call(axiosInstance.post, APIEndpoints.ClerkExamSessions, {
      organizerOid: form.organizerOid,
      examDateId: Number(form.examDateId),
      language: form.language,
      level: form.level,
      type: form.type,
      maxParticipantsTotal: Number(form.maxParticipantsTotal),
      maxParticipantsReadListen: Number(form.maxParticipantsReadListen) || null,
      maxParticipantsSpeakWrite: Number(form.maxParticipantsSpeakWrite) || null,
      startTimeReadListen: form.startTimeReadListen || null,
      startTimeSpeakWrite: form.startTimeSpeakWrite || null,
      location: form.location,
      contactName: form.contactName,
      contactEmail: form.contactEmail,
      contactPhoneNumber: form.contactPhoneNumber,
      officeOid: form.officeOid,
    });

    yield put(acceptCreateExamSession());
  } catch (error) {
    yield put(rejectCreateExamSession());

    const errorMessage = NotifierUtils.getAPIErrorMessage(
      error as AxiosError,
      t('yki.common.errors.savingExamSessionFailed'),
    );
    yield put(setAPIError(errorMessage));
  }
}

export function* watchClerkExamSession() {
  yield takeLatest(
    loadClerkExamSessionDetails.type,
    loadClerkExamSessionDetailsSaga,
  );
  yield takeLatest(
    loadOrganizerExamSessionDetails.type,
    loadOrganizerExamSessionDetailsSaga,
  );
  yield takeLatest(saveExamSession.type, saveExamSessionSaga);
  yield takeLatest(saveOrganizerExamSession.type, saveOrganizerExamSessionSaga);
  yield takeLatest(loadRelocateExamSessions.type, loadRelocateExamSessionsSaga);
  yield takeLatest(relocateRegistration.type, relocateRegistrationSaga);
  yield takeLatest(cancelRegistration.type, cancelRegistrationSaga);
  yield takeLatest(
    cancelOrganizerRegistration.type,
    cancelOrganizerRegistrationSaga,
  );
  yield takeLatest(createExamSession.type, createExamSessionSaga);
  yield takeLatest(
    createOrganizerExamSession.type,
    createOrganizerExamSessionSaga,
  );
}
