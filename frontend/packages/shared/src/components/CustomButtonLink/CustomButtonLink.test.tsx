import { fireEvent, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import {
  BrowserRouter,
  createMemoryRouter,
  MemoryRouter,
  Route,
  RouterProvider,
  Routes,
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

  it('renders one link with the button styling and link attributes', async () => {
    const user = userEvent.setup();
    render(
      <BrowserRouter>
        <CustomButtonLink
          to="/destination"
          target="_blank"
          rel="noreferrer"
          className="custom-class"
          variant="contained"
        >
          Continue
        </CustomButtonLink>
      </BrowserRouter>,
    );

    const link = screen.getByRole('link', { name: 'Continue' });
    expect(link).toHaveAttribute('href', '/destination');
    expect(link).toHaveAttribute('target', '_blank');
    expect(link).toHaveAttribute('rel', 'noreferrer');
    expect(link).toHaveClass(
      'MuiButton-root',
      'MuiButton-contained',
      'custom-class',
    );
    expect(link.querySelector('button, a')).toBeNull();
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
    await user.tab();
    expect(link).toHaveFocus();
    await user.tab();
    expect(document.body).toHaveFocus();
  });

  it('disables navigation and callbacks and skips the disabled control when tabbing', async () => {
    const user = userEvent.setup();
    const onClick = jest.fn();
    const router = createMemoryRouter([
      {
        path: '/',
        element: (
          <>
            <CustomButtonLink to="/destination" disabled onClick={onClick}>
              Continue
            </CustomButtonLink>
            <button>Next control</button>
          </>
        ),
      },
      { path: '/destination', element: <h1>Destination</h1> },
    ]);
    render(<RouterProvider router={router} />);

    const control = screen.getByRole('button', { name: 'Continue' });
    expect(control).toBeDisabled();
    expect(control).not.toHaveAttribute('href');
    expect(screen.queryByRole('link')).not.toBeInTheDocument();

    // A direct event also verifies that pointer-event styling is not the only guard.
    fireEvent.click(control);
    await user.tab();
    expect(screen.getByRole('button', { name: 'Next control' })).toHaveFocus();
    await user.keyboard('{Enter}');

    expect(onClick).not.toHaveBeenCalled();
    expect(router.state.location.pathname).toBe('/');
  });

  it('restores navigation when re-enabled', async () => {
    const user = userEvent.setup();
    const onClick = jest.fn();
    const view = (disabled: boolean) => (
      <MemoryRouter>
        <Routes>
          <Route
            path="/"
            element={
              <CustomButtonLink
                to="/destination"
                disabled={disabled}
                onClick={onClick}
              >
                Continue
              </CustomButtonLink>
            }
          />
          <Route path="/destination" element={<h1>Destination</h1>} />
        </Routes>
      </MemoryRouter>
    );
    const { rerender } = render(view(true));
    expect(screen.getByRole('button', { name: 'Continue' })).toBeDisabled();

    rerender(view(false));
    await user.click(screen.getByRole('link', { name: 'Continue' }));

    expect(
      await screen.findByRole('heading', { name: 'Destination' }),
    ).toBeVisible();
    expect(onClick).toHaveBeenCalledTimes(1);
  });
  it.each([false, true])(
    'preserves the sizing class, fullWidth and custom sx when disabled=%s',
    (disabled) => {
      const view = (props: { fullWidth?: boolean; sx?: { width: string } }) => (
        <BrowserRouter>
          <div style={{ display: 'flex', flexDirection: 'column', width: 900 }}>
            <CustomButtonLink to="/" disabled={disabled} {...props}>
              Continue
            </CustomButtonLink>
          </div>
        </BrowserRouter>
      );
      const { rerender } = render(view({}));
      expect(screen.getByText('Continue')).toHaveClass('custom-button-link');
      rerender(view({ fullWidth: true }));
      expect(screen.getByText('Continue')).toHaveStyle({ width: '100%' });
      expect(screen.getByText('Continue')).toHaveClass(
        'custom-button-link',
        'MuiButton-fullWidth',
      );
      rerender(view({ sx: { width: '240px' } }));
      expect(screen.getByText('Continue')).toHaveStyle({ width: '240px' });
    },
  );
});
