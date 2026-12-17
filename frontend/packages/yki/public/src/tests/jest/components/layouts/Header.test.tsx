import { render, screen } from '@testing-library/react';

import { Header } from 'components/layouts/Header';
import {
  SessionV2Response,
  SuomiFiAuthenticatedSession,
} from 'interfaces/session';
import { storeFeatureFlags } from 'redux/reducers/featureFlags';
import { acceptSession } from 'redux/reducers/session';
import { acceptSessionV2, loadSessionV2 } from 'redux/reducers/sessionV2';
import { acceptUserOpenRegistrations } from 'redux/reducers/userOpenRegistrations';
import { setupStore } from 'redux/store';
import { DefaultProviders } from 'tests/jest/utils/DefaultProviders';

const suomiFiAuthenticatedUser: SuomiFiAuthenticatedSession = {
  identity: {
    first_name: 'Susanna',
    ssn: '020502E902X',
    last_name: 'Uusivälimerkki',
  },
  'auth-method': 'SUOMIFI',
};

const openRegistrationsResponse = {
  open_registrations: [
    {
      exam_session_id: 1,
      registration_id: 999,
      expires_at: '2200-01-01',
    },
  ],
};

const renderHeader = (store: ReturnType<typeof setupStore>) =>
  render(
    <DefaultProviders store={store}>
      <Header />
    </DefaultProviders>,
  );

describe('Header', () => {
  it('should render Header correctly', () => {
    const store = setupStore();
    store.dispatch(storeFeatureFlags({ v2: false }));
    store.dispatch(acceptSession(suomiFiAuthenticatedUser));
    store.dispatch(acceptUserOpenRegistrations(openRegistrationsResponse));
    const { container } = renderHeader(store);
    expect(container).toMatchSnapshot();
  });

  it('should not show the session before the feature flags are loaded', () => {
    const store = setupStore();
    store.dispatch(acceptSession(suomiFiAuthenticatedUser));
    renderHeader(store);

    expect(
      screen.queryByText('Susanna Uusivälimerkki'),
    ).not.toBeInTheDocument();
  });

  describe('when V2 is enabled', () => {
    it('should show the Suomi.fi user and link to the V2 registration', () => {
      const sessionV2: SessionV2Response = {
        user: {
          auth_method: 'SUOMI_FI',
          first_name: 'Susanna',
          last_name: 'Uusivälimerkki',
        },
      };
      const store = setupStore();
      store.dispatch(storeFeatureFlags({ v2: true }));
      store.dispatch(acceptSessionV2(sessionV2));
      store.dispatch(acceptUserOpenRegistrations(openRegistrationsResponse));
      const { container } = renderHeader(store);

      expect(screen.getByText('Susanna Uusivälimerkki')).toBeInTheDocument();
      expect(
        container.querySelector(
          'a[href="/yki/ilmoittautuminen/v2/tutkintotilaisuus/1/999"]',
        ),
      ).toBeInTheDocument();
    });

    it('should show the email of an email user', () => {
      const store = setupStore();
      store.dispatch(storeFeatureFlags({ v2: true }));
      store.dispatch(
        acceptSessionV2({
          user: { auth_method: 'EMAIL', email: 'testi@foo.bar' },
        }),
      );
      renderHeader(store);

      expect(screen.getByText('testi@foo.bar')).toBeInTheDocument();
    });

    it('should show the legacy session when the user is not logged in on V2', () => {
      const store = setupStore();
      store.dispatch(storeFeatureFlags({ v2: true }));
      store.dispatch(acceptSession(suomiFiAuthenticatedUser));
      store.dispatch(acceptSessionV2({ user: null }));
      store.dispatch(acceptUserOpenRegistrations(openRegistrationsResponse));
      const { container } = renderHeader(store);

      expect(screen.getByText('Susanna Uusivälimerkki')).toBeInTheDocument();
      expect(
        container.querySelector(
          'a[href="/yki/ilmoittautuminen/tutkintotilaisuus/1/999"]',
        ),
      ).toBeInTheDocument();
    });

    it('should prefer the V2 session over the legacy session', () => {
      const store = setupStore();
      store.dispatch(storeFeatureFlags({ v2: true }));
      store.dispatch(acceptSession(suomiFiAuthenticatedUser));
      store.dispatch(
        acceptSessionV2({
          user: { auth_method: 'EMAIL', email: 'testi@foo.bar' },
        }),
      );
      renderHeader(store);

      expect(screen.getByText('testi@foo.bar')).toBeInTheDocument();
      expect(
        screen.queryByText('Susanna Uusivälimerkki'),
      ).not.toBeInTheDocument();
    });

    it('should not show any session before the V2 session is loaded', () => {
      const store = setupStore();
      store.dispatch(storeFeatureFlags({ v2: true }));
      store.dispatch(acceptSession(suomiFiAuthenticatedUser));
      store.dispatch(loadSessionV2());
      renderHeader(store);

      expect(
        screen.queryByText('Susanna Uusivälimerkki'),
      ).not.toBeInTheDocument();
    });
  });
});
