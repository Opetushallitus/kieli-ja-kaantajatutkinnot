import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {
  BrowserRouter,
  createMemoryRouter,
  RouterProvider,
} from 'react-router';

import { CustomButtonLink } from './CustomButtonLink';

describe('CustomButtonLink', () => {
  it('should render correctly', () => {
    const { container } = render(
      <BrowserRouter>
        <CustomButtonLink to="/" />
      </BrowserRouter>,
    );

    expect(container).toMatchSnapshot();
  });

  it.each(['click', 'Enter'])(
    'navigates and calls onClick once on %s',
    async (activation) => {
      const user = userEvent.setup();
      const onClick = jest.fn();
      const router = createMemoryRouter([
        {
          path: '/',
          element: (
            <CustomButtonLink to="/destination" onClick={onClick}>
              Continue
            </CustomButtonLink>
          ),
        },
        { path: '/destination', element: <h1>Destination</h1> },
      ]);
      render(<RouterProvider router={router} />);

      const control = screen.getByText('Continue');
      if (activation === 'click') {
        await user.click(control);
      } else {
        control.focus();
        await user.keyboard('{Enter}');
      }

      expect(
        await screen.findByRole('heading', { name: 'Destination' }),
      ).toBeVisible();
      expect(router.state.location.pathname).toBe('/destination');
      expect(onClick).toHaveBeenCalledTimes(1);
    },
  );

  it('lets onClick prevent navigation', async () => {
    const user = userEvent.setup();
    const router = createMemoryRouter([
      {
        path: '/',
        element: (
          <CustomButtonLink
            to="/destination"
            onClick={(event) => event.preventDefault()}
          >
            Continue
          </CustomButtonLink>
        ),
      },
      { path: '/destination', element: <h1>Destination</h1> },
    ]);
    render(<RouterProvider router={router} />);

    await user.click(screen.getByText('Continue'));

    expect(router.state.location.pathname).toBe('/');
    expect(
      screen.queryByRole('heading', { name: 'Destination' }),
    ).not.toBeInTheDocument();
  });
});
