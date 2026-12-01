import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import dayjs from 'dayjs';
import { use } from 'i18next';
import { initReactI18next } from 'react-i18next';
import { Route, Routes } from 'react-router';

import { ClerkExamSessionRegistrations } from 'components/clerkExamSession/ClerkExamSessionRegistrations';
import {
  ExamSessionType,
  RegistrationKind,
  RegistrationStates,
} from 'enums/app';
import { ClerkRegistration } from 'interfaces/clerkRegistration';
import { RouteType } from 'interfaces/user';
import commonFI from 'public/i18n/fi-FI/common.json';
import publicFI from 'public/i18n/fi-FI/public.json';
import { DefaultProviders } from 'tests/jest/utils/DefaultProviders';
import { clerkExamSession } from 'tests/msw/fixtures/clerkExamSession';
import { registrations } from 'tests/msw/fixtures/clerkExamSessionRegistrations';
import { SerializationUtils } from 'utils/serialization';

jest.unmock('configs/i18n');

const registration = (
  id: number,
  state: RegistrationStates,
  kind = RegistrationKind.Admission,
): ClerkRegistration => ({
  ...registrations[0],
  id,
  state,
  kind,
  person: { ...registrations[0].person, firstName: `Person${id}` },
  registrationDate: dayjs('2026-10-01'),
  queuePosition: kind === RegistrationKind.Queue ? id : null,
});

const examSession = {
  ...SerializationUtils.deserializeClerkExamSessionResponse(clerkExamSession),
  registrations: [
    registration(1, RegistrationStates.Completed),
    registration(2, RegistrationStates.Submitted),
    registration(3, RegistrationStates.Submitted, RegistrationKind.Queue),
    registration(4, RegistrationStates.PaidAndCancelled),
    registration(5, RegistrationStates.Cancelled),
    registration(6, RegistrationStates.Cancelled, RegistrationKind.Queue),
    registration(7, RegistrationStates.Expired),
    registration(8, RegistrationStates.Started),
    registration(12, RegistrationStates.Expired, RegistrationKind.Queue),
  ],
};

const sortableRegistrations = [
  {
    ...registration(1, RegistrationStates.Completed),
    person: { ...registrations[0].person, firstName: 'Zed', lastName: 'Öhman' },
    partialExamType: 'ALL_PARTS',
    registrationDate: dayjs('2026-01-15'),
  },
  {
    ...registration(2, RegistrationStates.Submitted),
    person: { ...registrations[0].person, firstName: 'Zed', lastName: 'Aalto' },
    partialExamType: 'READ',
    registrationDate: dayjs('2025-12-30'),
  },
  {
    ...registration(3, RegistrationStates.Completed),
    person: {
      ...registrations[0].person,
      firstName: 'Anna',
      lastName: 'Aalto',
    },
    partialExamType: 'SPEAK',
    registrationDate: dayjs('2026-02-01'),
  },
  {
    ...registration(4, RegistrationStates.Submitted),
    person: { ...registrations[0].person, firstName: 'Åsa', lastName: 'Åberg' },
    partialExamType: 'READ',
    registrationDate: dayjs('2026-01-02'),
  },
];
const sortedNames = (ids: number[]) =>
  ids.map((id) => {
    const { person } = sortableRegistrations[id - 1];

    return `${person.firstName} ${person.lastName}`;
  });

beforeAll(async () => {
  await use(initReactI18next).init({
    lng: 'fi-FI',
    fallbackLng: 'fi-FI',
    resources: { 'fi-FI': { public: publicFI, common: commonFI } },
  });
});

const participantNames = () =>
  within(screen.getByRole('table'))
    .queryAllByRole('link')
    .map((link) => link.textContent);

describe.each<RouteType>(['clerk', 'organizer'])(
  '%s exam registrations',
  (route) => {
    it('offers the session payment report only on the organiser route', async () => {
      const user = userEvent.setup();
      const open = jest.spyOn(window, 'open').mockImplementation(() => null);
      window.history.replaceState({}, '', '/organizer/test-organizer');
      try {
        render(
          <DefaultProviders>
            <Routes>
              <Route
                path="/organizer/:oid"
                element={
                  <ClerkExamSessionRegistrations
                    examSession={examSession}
                    route={route}
                  />
                }
              />
            </Routes>
          </DefaultProviders>,
        );
        expect(
          screen.getByRole('button', { name: 'Lataa excel' }),
        ).toBeVisible();
        if (route === 'organizer') {
          await user.click(
            screen.getByRole('button', { name: 'Lataa maksuraportti' }),
          );
          expect(open).toHaveBeenCalledWith(
            `/yki/v2/api/organizer/test-organizer/examSession/${examSession.id}/paymentReport/excel`,
          );
        } else {
          expect(
            screen.queryByRole('button', { name: 'Lataa maksuraportti' }),
          ).not.toBeInTheDocument();
        }
      } finally {
        open.mockRestore();
        window.history.replaceState({}, '', '/');
      }
    });

    it('keeps all queue registrations separate from admission status tabs', async () => {
      const user = userEvent.setup();
      render(
        <DefaultProviders>
          <ClerkExamSessionRegistrations
            examSession={examSession}
            route={route}
          />
        </DefaultProviders>,
      );

      expect(
        screen.getByRole('button', { name: 'Ilmoittautuneet (2)' }),
      ).toHaveAttribute('aria-pressed', 'true');
      expect(participantNames()).toEqual([
        'Person1 Testaaja',
        'Person2 Testaaja',
      ]);

      await user.click(screen.getByRole('button', { name: 'Jonossa (3)' }));
      expect(participantNames()).toEqual([
        'Person3 Testaaja',
        'Person6 Testaaja',
        'Person12 Testaaja',
      ]);
      expect(screen.getByText('Jonotus peruttu')).toBeInTheDocument();
      expect(screen.getByText('Erääntynyt')).toBeInTheDocument();
      expect(
        within(screen.getByRole('table')).getAllByRole('columnheader'),
      ).toHaveLength(route === 'organizer' ? 6 : 5);

      await user.click(
        screen.getByRole('button', { name: 'Maksanut ja peruttu (1)' }),
      );
      expect(participantNames()).toEqual(['Person4 Testaaja']);

      await user.click(
        screen.getByRole('button', { name: 'Peruttu tai erääntynyt (2)' }),
      );
      expect(participantNames()).toEqual([
        'Person5 Testaaja',
        'Person7 Testaaja',
      ]);
      expect(screen.getByText('Peruttu')).toBeInTheDocument();
      expect(screen.queryByText('Jonotus peruttu')).not.toBeInTheDocument();
      expect(screen.getByText('Erääntynyt')).toBeInTheDocument();
      expect(screen.queryByText('Peru osallistuminen')).not.toBeInTheDocument();
    });
    it.each([
      RegistrationStates.Completed,
      RegistrationStates.Submitted,
      RegistrationStates.Started,
      RegistrationStates.Expired,
      RegistrationStates.Cancelled,
      RegistrationStates.PaidAndCancelled,
    ])(
      'keeps a %s queue registration exclusively in the queue tab',
      async (state) => {
        const user = userEvent.setup();
        render(
          <DefaultProviders>
            <ClerkExamSessionRegistrations
              examSession={{
                ...examSession,
                registrations: [registration(1, state, RegistrationKind.Queue)],
              }}
              route={route}
            />
          </DefaultProviders>,
        );

        for (const name of [
          'Ilmoittautuneet (0)',
          'Maksanut ja peruttu (0)',
          'Peruttu tai erääntynyt (0)',
        ]) {
          await user.click(screen.getByRole('button', { name }));
          expect(participantNames()).toEqual([]);
        }
        await user.click(screen.getByRole('button', { name: 'Jonossa (1)' }));
        expect(participantNames()).toEqual(['Person1 Testaaja']);
      },
    );

    it('labels full exams as all subtests without redundant participant counts', () => {
      render(
        <DefaultProviders>
          <ClerkExamSessionRegistrations
            examSession={examSession}
            route={route}
          />
        </DefaultProviders>,
      );
      expect(screen.getAllByText('Kaikki osakokeet')).toHaveLength(2);
      expect(screen.queryByText('Koko tutkinto')).not.toBeInTheDocument();
      expect(screen.queryByText(/Ilmoittautuneita:/)).not.toBeInTheDocument();
    });

    it.each([
      {
        type: ExamSessionType.READ_SPEAK,
        first: 'READ',
        second: 'SPEAK',
        firstLabel: 'Tekstin ymmärtäminen',
        secondLabel: 'Puhuminen',
        combinedLabel: 'Tekstin ymmärtäminen ja puhuminen',
      },
      {
        type: ExamSessionType.LISTEN_WRITE,
        first: 'LISTEN',
        second: 'WRITE',
        firstLabel: 'Puheen ymmärtäminen',
        secondLabel: 'Kirjoittaminen',
        combinedLabel: 'Puheen ymmärtäminen ja kirjoittaminen',
      },
    ])(
      'counts only active admissions, including combinations for $type',
      async ({
        type,
        first,
        second,
        firstLabel,
        secondLabel,
        combinedLabel,
      }) => {
        const user = userEvent.setup();
        render(
          <DefaultProviders>
            <ClerkExamSessionRegistrations
              examSession={{
                ...examSession,
                type,
                maxParticipantsReadListen: 12,
                maxParticipantsSpeakWrite: 8,
                registrations: [
                  ...examSession.registrations,
                  {
                    ...registration(9, RegistrationStates.Completed),
                    partialExamType: first,
                  },
                  {
                    ...registration(10, RegistrationStates.Submitted),
                    partialExamType: second,
                  },
                  {
                    ...registration(11, RegistrationStates.Submitted),
                    partialExamType: first,
                  },
                ],
              }}
              route={route}
            />
          </DefaultProviders>,
        );
        expect(
          screen.getByRole('button', { name: 'Ilmoittautuneet (5)' }),
        ).toBeInTheDocument();
        expect(participantNames()).toHaveLength(5);
        expect(screen.getByText(`${firstLabel}: 4 / 12`)).toBeInTheDocument();
        expect(screen.getByText(`${secondLabel}: 3 / 8`)).toBeInTheDocument();
        expect(screen.getByText(`${combinedLabel}: 2`)).toBeInTheDocument();
        expect(screen.getAllByText(combinedLabel)).toHaveLength(2);
        await user.click(screen.getByRole('button', { name: 'Jonossa (3)' }));
        expect(
          screen.queryByText(`${combinedLabel}: 2`),
        ).not.toBeInTheDocument();
      },
    );
    it.each([
      {
        column: 'personName',
        ascending: [3, 2, 4, 1],
        descending: [1, 4, 2, 3],
      },
      {
        column: 'partialExamType',
        ascending: [1, 3, 2, 4],
        descending: [2, 4, 3, 1],
      },
      {
        column: 'registrationState',
        ascending: [2, 4, 1, 3],
        descending: [1, 3, 2, 4],
      },
      {
        column: 'examSessionRegistrationDate',
        ascending: [2, 4, 1, 3],
        descending: [3, 1, 4, 2],
      },
    ] as const)(
      'sorts $column ascending, descending and back to original order',
      async ({ column, ascending, descending }) => {
        const user = userEvent.setup();
        render(
          <DefaultProviders>
            <ClerkExamSessionRegistrations
              examSession={{
                ...examSession,
                registrations: sortableRegistrations,
              }}
              route={route}
            />
          </DefaultProviders>,
        );
        const label =
          publicFI.yki.component.clerkCustomer.details.listing.columns[column];
        const header = screen.getByRole('columnheader', { name: label });
        const button = within(header).getByRole('button', { name: label });
        await user.click(button);
        expect(header).toHaveAttribute('aria-sort', 'ascending');
        expect(participantNames()).toEqual(sortedNames([...ascending]));
        await user.click(button);
        expect(header).toHaveAttribute('aria-sort', 'descending');
        expect(participantNames()).toEqual(sortedNames([...descending]));
        await user.click(button);
        expect(header).not.toHaveAttribute('aria-sort');
        expect(participantNames()).toEqual(sortedNames([1, 2, 3, 4]));
        expect(sortableRegistrations.map(({ id }) => id)).toEqual([1, 2, 3, 4]);
      },
    );

    it('sorts active, cancelled and expired queue entries by their displayed status', async () => {
      const user = userEvent.setup();
      render(
        <DefaultProviders>
          <ClerkExamSessionRegistrations
            examSession={examSession}
            route={route}
          />
        </DefaultProviders>,
      );
      await user.click(screen.getByRole('button', { name: 'Jonossa (3)' }));
      await user.click(
        screen.getByRole('button', {
          name: publicFI.yki.component.clerkCustomer.details.listing.columns
            .registrationState,
        }),
      );
      expect(participantNames()).toEqual([
        'Person3 Testaaja',
        'Person12 Testaaja',
        'Person6 Testaaja',
      ]);
    });

    it.each([
      {
        kind: RegistrationKind.Queue,
        state: RegistrationStates.Submitted,
        tab: 'Jonossa (4)',
      },
      {
        kind: RegistrationKind.Admission,
        state: RegistrationStates.PaidAndCancelled,
        tab: 'Maksanut ja peruttu (4)',
      },
    ])('sorts the $tab tab', async ({ kind, state, tab }) => {
      const user = userEvent.setup();
      render(
        <DefaultProviders>
          <ClerkExamSessionRegistrations
            examSession={{
              ...examSession,
              registrations: sortableRegistrations.map((r) => ({
                ...r,
                kind,
                state,
                queuePosition: r.id,
              })),
            }}
            route={route}
          />
        </DefaultProviders>,
      );
      await user.click(screen.getByRole('button', { name: tab }));
      await user.click(
        screen.getByRole('button', {
          name: publicFI.yki.component.clerkCustomer.details.listing.columns
            .personName,
        }),
      );
      expect(participantNames()).toEqual(sortedNames([3, 2, 4, 1]));
      if (kind === RegistrationKind.Queue) {
        expect(
          within(screen.getByRole('table'))
            .getAllByRole('row')
            .slice(1)
            .map((row) => within(row).getAllByRole('cell')[0].textContent),
        ).toEqual(['3', '2', '4', '1']);
      }
    });
    it('filters paid admissions while preserving totals, sorting and the other tabs', async () => {
      const user = userEvent.setup();
      render(
        <DefaultProviders>
          <ClerkExamSessionRegistrations
            examSession={{ ...examSession, type: ExamSessionType.READ_SPEAK }}
            route={route}
          />
        </DefaultProviders>,
      );
      await user.click(
        screen.getByRole('checkbox', { name: 'Näytä vain maksaneet' }),
      );
      expect(participantNames()).toEqual(['Person1 Testaaja']);
      expect(
        screen.getByRole('button', { name: 'Ilmoittautuneet (2)' }),
      ).toBeInTheDocument();
      expect(
        screen.getByText('Tekstin ymmärtäminen ja puhuminen: 2'),
      ).toBeInTheDocument();
      await user.click(
        screen.getByRole('button', {
          name: publicFI.yki.component.clerkCustomer.details.listing.columns
            .personName,
        }),
      );
      expect(participantNames()).toEqual(['Person1 Testaaja']);
      await user.click(screen.getByRole('button', { name: 'Jonossa (3)' }));
      expect(participantNames()).toEqual([
        'Person12 Testaaja',
        'Person3 Testaaja',
        'Person6 Testaaja',
      ]);
      expect(
        screen.queryByRole('checkbox', { name: 'Näytä vain maksaneet' }),
      ).not.toBeInTheDocument();
      await user.click(
        screen.getByRole('button', { name: 'Maksanut ja peruttu (1)' }),
      );
      expect(participantNames()).toEqual(['Person4 Testaaja']);
      await user.click(
        screen.getByRole('button', { name: 'Ilmoittautuneet (2)' }),
      );
      expect(
        screen.getByRole('checkbox', { name: 'Näytä vain maksaneet' }),
      ).toBeChecked();
      expect(participantNames()).toEqual(['Person1 Testaaja']);
      await user.click(
        screen.getByRole('checkbox', { name: 'Näytä vain maksaneet' }),
      );
      expect(participantNames()).toEqual([
        'Person1 Testaaja',
        'Person2 Testaaja',
      ]);
    });
    it('renders empty tabs and zero subtest counts', async () => {
      const user = userEvent.setup();
      render(
        <DefaultProviders>
          <ClerkExamSessionRegistrations
            examSession={{
              ...examSession,
              type: ExamSessionType.READ_SPEAK,
              registrations: [],
            }}
            route={route}
          />
        </DefaultProviders>,
      );
      expect(
        screen.getByText('Tekstin ymmärtäminen: 0 / 10'),
      ).toBeInTheDocument();
      expect(screen.getByText('Puhuminen: 0 / 10')).toBeInTheDocument();
      expect(
        screen.getByText('Tekstin ymmärtäminen ja puhuminen: 0'),
      ).toBeInTheDocument();
      for (const tab of [
        'Ilmoittautuneet (0)',
        'Jonossa (0)',
        'Maksanut ja peruttu (0)',
        'Peruttu tai erääntynyt (0)',
      ]) {
        await user.click(screen.getByRole('button', { name: tab }));
        expect(participantNames()).toEqual([]);
      }
    });

    it('keeps unpaid registrations accessible when the paid-only result is empty', async () => {
      const user = userEvent.setup();
      render(
        <DefaultProviders>
          <ClerkExamSessionRegistrations
            examSession={{
              ...examSession,
              registrations: [registration(1, RegistrationStates.Submitted)],
            }}
            route={route}
          />
        </DefaultProviders>,
      );
      await user.click(
        screen.getByRole('checkbox', { name: 'Näytä vain maksaneet' }),
      );
      expect(participantNames()).toEqual([]);
      expect(
        screen.getByRole('button', { name: 'Ilmoittautuneet (1)' }),
      ).toBeInTheDocument();
      await user.click(
        screen.getByRole('checkbox', { name: 'Näytä vain maksaneet' }),
      );
      expect(participantNames()).toEqual(['Person1 Testaaja']);
    });

    it('sorts combination registrations by the displayed partial-exam label', async () => {
      const user = userEvent.setup();
      render(
        <DefaultProviders>
          <ClerkExamSessionRegistrations
            examSession={{
              ...examSession,
              type: ExamSessionType.READ_SPEAK,
              registrations: sortableRegistrations,
            }}
            route={route}
          />
        </DefaultProviders>,
      );
      const button = screen.getByRole('button', {
        name: publicFI.yki.component.clerkCustomer.details.listing.columns
          .partialExamType,
      });
      await user.click(button);
      expect(participantNames()).toEqual(sortedNames([3, 2, 4, 1]));
      await user.click(button);
      expect(participantNames()).toEqual(sortedNames([1, 2, 4, 3]));
    });
  },
);
