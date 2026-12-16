import { APIResponseStatus } from 'shared/enums';

import { RootState } from 'configs/redux';
import { FeatureFlagsState } from 'redux/reducers/featureFlags';

export const featureFlagsSelector = (state: RootState): FeatureFlagsState =>
  state.featureFlags;

/**
 * True when the flags have been loaded or their loading failed. A failure counts as all flags off.
 */
export const featureFlagsLoadedSelector = (state: RootState): boolean =>
  state.featureFlags.status === APIResponseStatus.Success ||
  state.featureFlags.status === APIResponseStatus.Error;

export const isV2EnabledSelector = (state: RootState): boolean =>
  state.featureFlags.v2 === true;
