import { configureStore } from '@reduxjs/toolkit';
import { fireEvent, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';

import { ClerkExamSessionEditModal } from 'components/clerkExamSession/ClerkExamSessionEditModal';
import { ExamSessionType } from 'enums/app';
import { ClerkExamSession } from 'interfaces/clerkExamSession';
import { RouteType } from 'interfaces/user';
import {
  saveExamSession,
  saveOrganizerExamSession,
} from 'redux/reducers/clerkExamSession';
import { rootReducer } from 'redux/store';
import { DefaultProviders } from 'tests/jest/utils/DefaultProviders';
import { clerkExamSession } from 'tests/msw/fixtures/clerkExamSession';
import { SerializationUtils } from 'utils/serialization';

const scrollIntoView = jest.fn();

beforeEach(() => {
  HTMLElement.prototype.scrollIntoView = scrollIntoView;
  scrollIntoView.mockClear();
});

const renderModal = (
  overrides: Partial<ClerkExamSession> = {},
  route: RouteType = 'clerk',
) => {
  const store = configureStore({ reducer: rootReducer });
  const dispatch = jest.spyOn(store, 'dispatch');
  const details = {
    ...SerializationUtils.deserializeClerkExamSessionResponse(clerkExamSession),
    type: ExamSessionType.READ_SPEAK,
    startTimeReadListen: '11:00',
    startTimeSpeakWrite: '14:00',
    ...overrides,
  };
  render(
    <DefaultProviders store={store}>
      <ClerkExamSessionEditModal
        isOpen={true}
        setIsOpen={jest.fn()}
        examSessionDetails={details}
        examDates={[]}
        route={route}
        oid={details.organizerOid}
      />
    </DefaultProviders>,
  );

  return {
    dispatch,
    save: () =>
      userEvent
        .setup()
        .click(screen.getByRole('button', { name: 'saveButton' })),
    startTimes: () => screen.getAllByLabelText('fields.startTime'),
  };
};

describe.each<RouteType>(['clerk', 'organizer'])('%s start times', (route) => {
  it.each([ExamSessionType.READ_SPEAK, ExamSessionType.LISTEN_WRITE])(
    'blocks invalid %s times and clears each error when corrected',
    async (type) => {
      const { dispatch, save, startTimes } = renderModal(
        { type, startTimeReadListen: '14:00', startTimeSpeakWrite: '13:00' },
        route,
      );
      expect(
        screen.queryByText('errors.startTimeReadListenNotAllowed'),
      ).not.toBeInTheDocument();
      await save();
      expect(dispatch).not.toHaveBeenCalled();
      expect(
        screen.getByText('errors.startTimeReadListenNotAllowed'),
      ).toBeInTheDocument();
      expect(
        screen.getByText('errors.startTimeSpeakWriteNotAllowed'),
      ).toBeInTheDocument();
      const [readListen, speakWrite] = startTimes();
      expect(readListen).toBeInvalid();
      expect(speakWrite).toBeInvalid();
      expect(screen.getByRole('button', { name: 'saveButton' })).toHaveFocus();
      expect(scrollIntoView).toHaveBeenCalledTimes(1);
      expect(scrollIntoView).toHaveBeenCalledWith({
        behavior: 'smooth',
        block: 'center',
        inline: 'nearest',
      });
      expect(scrollIntoView.mock.contexts[0]).toContainElement(readListen);

      await save();
      expect(scrollIntoView).toHaveBeenCalledTimes(2);
      expect(screen.getByRole('button', { name: 'saveButton' })).toHaveFocus();

      fireEvent.change(readListen, { target: { value: '15:00' } });
      expect(readListen).toBeValid();
      expect(speakWrite).toBeInvalid();
      expect(
        screen.queryByText('errors.startTimeReadListenNotAllowed'),
      ).not.toBeInTheDocument();
      expect(scrollIntoView).toHaveBeenCalledTimes(2);

      await save();
      expect(scrollIntoView).toHaveBeenCalledTimes(3);
      expect(scrollIntoView.mock.contexts[2]).toContainElement(speakWrite);
      expect(screen.getByRole('button', { name: 'saveButton' })).toHaveFocus();

      fireEvent.change(speakWrite, { target: { value: '14:30' } });
      expect(speakWrite).toBeValid();
      expect(
        screen.queryByText('errors.startTimeSpeakWriteNotAllowed'),
      ).not.toBeInTheDocument();

      await save();
      expect(scrollIntoView).toHaveBeenCalledTimes(3);
      const saveAction =
        route === 'clerk' ? saveExamSession : saveOrganizerExamSession;
      expect(dispatch).toHaveBeenCalledWith(
        expect.objectContaining({
          type: saveAction.type,
          payload: expect.objectContaining({
            form: expect.objectContaining({
              startTimeReadListen: '15:00',
              startTimeSpeakWrite: '14:30',
            }),
          }),
        }),
      );
    },
  );
});

it.each([
  ['08:00', '14:00'],
  ['13:00', '16:00'],
  ['15:00', '14:01'],
  ['18:00', '15:59'],
  ['12:59', '14:30'],
  ['17:59', '15:00'],
])(
  'accepts allowed times %s and %s',
  async (startTimeReadListen, startTimeSpeakWrite) => {
    const { dispatch, save } = renderModal({
      startTimeReadListen,
      startTimeSpeakWrite,
    });
    await save();
    expect(scrollIntoView).not.toHaveBeenCalled();
    expect(dispatch).toHaveBeenCalledWith(
      expect.objectContaining({ type: saveExamSession.type }),
    );
  },
);

it.each(['07:59', '13:01', '14:59', '18:01', '23:59'])(
  'rejects reading/listening time %s without marking speaking/writing invalid',
  async (startTimeReadListen) => {
    const { dispatch, save, startTimes } = renderModal({ startTimeReadListen });
    await save();
    expect(dispatch).not.toHaveBeenCalled();
    expect(startTimes()[0]).toBeInvalid();
    expect(startTimes()[1]).toBeValid();
    expect(
      screen.getByText('errors.startTimeReadListenNotAllowed'),
    ).toBeInTheDocument();
  },
);

it.each(['00:00', '13:59', '16:01', '23:59'])(
  'rejects speaking/writing time %s without marking reading/listening invalid',
  async (startTimeSpeakWrite) => {
    const { dispatch, save, startTimes } = renderModal({ startTimeSpeakWrite });
    await save();
    expect(dispatch).not.toHaveBeenCalled();
    expect(startTimes()[0]).toBeValid();
    expect(startTimes()[1]).toBeInvalid();
    expect(
      screen.getByText('errors.startTimeSpeakWriteNotAllowed'),
    ).toBeInTheDocument();
  },
);

it.each(['startTimeReadListen', 'startTimeSpeakWrite'])(
  'shows the required message only for an empty %s field',
  async (field) => {
    const { dispatch, save, startTimes } = renderModal({ [field]: '' });
    await save();
    expect(dispatch).not.toHaveBeenCalled();
    expect(screen.getAllByText('errors.required')).toHaveLength(1);
    expect(startTimes()[field === 'startTimeReadListen' ? 0 : 1]).toBeInvalid();
    expect(startTimes()[field === 'startTimeReadListen' ? 1 : 0]).toBeValid();
  },
);

it('does not validate start times for a full exam', async () => {
  const { dispatch, save } = renderModal({
    type: ExamSessionType.FULL,
    startTimeReadListen: '',
    startTimeSpeakWrite: '13:00',
  });
  await save();
  expect(screen.queryByLabelText('fields.startTime')).not.toBeInTheDocument();
  expect(dispatch).toHaveBeenCalledWith(
    expect.objectContaining({ type: saveExamSession.type }),
  );
});
