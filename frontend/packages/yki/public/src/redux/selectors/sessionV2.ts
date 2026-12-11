import { RootState } from 'configs/redux';
import { SessionV2State } from 'redux/reducers/sessionV2';

export const sessionV2Selector = (state: RootState): SessionV2State =>
  state.sessionV2;
