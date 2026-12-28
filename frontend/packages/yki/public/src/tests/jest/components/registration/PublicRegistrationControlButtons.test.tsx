import { configureStore } from '@reduxjs/toolkit';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Provider } from 'react-redux';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { Notifier, NotifierContextProvider } from 'shared/components';
import { APIResponseStatus } from 'shared/enums';

import { PublicRegistrationControlButtons } from 'components/registration/PublicRegistrationControlButtons';
import { AppRoutes } from 'enums/app';
import { PublicRegistrationFormStep } from 'enums/publicRegistration';
import { useRegistrationNavigationProtection } from 'hooks/useNavigationProtection';
import { YkiThemeProvider } from 'ophTheme/YkiThemeProvider';
import { cancelRegistration, initialState } from 'redux/reducers/registration';
import { rootReducer } from 'redux/store';

const registrationPath = '/registration-in-progress';

const RegistrationControls = ({
  step,
}: {
  step: PublicRegistrationFormStep;
}) => {
  useRegistrationNavigationProtection(
    step === PublicRegistrationFormStep.Register,
    <p>Abort registration?</p>,
  );

  return <PublicRegistrationControlButtons />;
};

const renderControls = (step: PublicRegistrationFormStep) => {
  // Leave the cancellation request pending to verify navigation does not wait for it.
  const store = configureStore({
    reducer: rootReducer,
    preloadedState: {
      registration: { ...initialState, activeStep: step },
    },
  });
  const dispatch = jest.spyOn(store, 'dispatch');
  const router = createMemoryRouter(
    [
      { path: registrationPath, element: <RegistrationControls step={step} /> },
      { path: AppRoutes.Registration, element: <h1>Registration home</h1> },
    ],
    { initialEntries: [registrationPath] },
  );

  render(
    <Provider store={store}>
      <YkiThemeProvider>
        <NotifierContextProvider>
          <Notifier />
          <RouterProvider router={router} />
        </NotifierContextProvider>
      </YkiThemeProvider>
    </Provider>,
  );

  return { store, dispatch, router, user: userEvent.setup() };
};

describe('aborting registration', () => {
  it.each(['click', 'Enter'])(
    'cancels the reservation and navigates from identification on %s',
    async (activation) => {
      const { store, dispatch, router, user } = renderControls(
        PublicRegistrationFormStep.Identify,
      );
      const abort = screen.getByTestId(
        'public-registration__controlButtons__abort',
      );

      if (activation === 'click') {
        await user.click(abort);
      } else {
        abort.focus();
        await user.keyboard('{Enter}');
      }

      expect(
        await screen.findByRole('heading', { name: 'Registration home' }),
      ).toBeVisible();
      expect(router.state.location.pathname).toBe(AppRoutes.Registration);
      expect(dispatch).toHaveBeenCalledTimes(1);
      expect(dispatch).toHaveBeenCalledWith(cancelRegistration());
      expect(store.getState().registration.cancelRegistration.status).toBe(
        APIResponseStatus.InProgress,
      );
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    },
  );

  it('only cancels and leaves the form after confirmation', async () => {
    const { dispatch, router, user } = renderControls(
      PublicRegistrationFormStep.Register,
    );

    await user.click(
      screen.getByTestId('public-registration__controlButtons__abort'),
    );

    const dialog = await screen.findByRole('dialog');
    expect(router.state.location.pathname).toBe(registrationPath);
    expect(dispatch).not.toHaveBeenCalled();

    await user.click(
      within(dialog).getByRole('button', { name: 'actions.confirm' }),
    );

    expect(
      await screen.findByRole('heading', { name: 'Registration home' }),
    ).toBeVisible();
    expect(router.state.location.pathname).toBe(AppRoutes.Registration);
    expect(dispatch).toHaveBeenCalledTimes(1);
    expect(dispatch).toHaveBeenCalledWith(cancelRegistration());
  });

  it.each(['cancel', 'Escape'])(
    'stays on the form without cancelling when the dialog is dismissed with %s',
    async (dismissal) => {
      const { dispatch, router, user } = renderControls(
        PublicRegistrationFormStep.Register,
      );

      await user.click(
        screen.getByTestId('public-registration__controlButtons__abort'),
      );
      const dialog = await screen.findByRole('dialog');

      if (dismissal === 'cancel') {
        await user.click(
          within(dialog).getByRole('button', { name: 'actions.cancel' }),
        );
      } else {
        await user.keyboard('{Escape}');
      }

      expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
      expect(router.state.location.pathname).toBe(registrationPath);
      expect(dispatch).not.toHaveBeenCalled();
    },
  );
});
