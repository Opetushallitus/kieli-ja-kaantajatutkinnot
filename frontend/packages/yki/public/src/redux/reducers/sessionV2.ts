import { createSlice, PayloadAction } from '@reduxjs/toolkit';
import { APIResponseStatus } from 'shared/enums';

import { SessionV2Response, SessionV2User } from 'interfaces/session';

export interface SessionV2State {
  status: APIResponseStatus;
  user?: SessionV2User;
}

const initialState: SessionV2State = {
  status: APIResponseStatus.NotStarted,
};

const sessionV2Slice = createSlice({
  name: 'sessionV2',
  initialState,
  reducers: {
    acceptSessionV2(state, action: PayloadAction<SessionV2Response>) {
      state.status = APIResponseStatus.Success;
      state.user = action.payload.user ?? undefined;
    },
    loadSessionV2(state) {
      state.status = APIResponseStatus.InProgress;
    },
    rejectSessionV2(state) {
      state.status = APIResponseStatus.Error;
      state.user = undefined;
    },
  },
});

export const sessionV2Reducer = sessionV2Slice.reducer;
export const { acceptSessionV2, loadSessionV2, rejectSessionV2 } =
  sessionV2Slice.actions;
