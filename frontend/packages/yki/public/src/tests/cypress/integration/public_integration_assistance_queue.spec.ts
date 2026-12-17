import { http, HttpResponse } from 'msw';

import { APIEndpoints } from 'enums/api';
import { ExamLanguage, ExamLevel, RegistrationKind } from 'enums/app';
import { ExamSessionResponse } from 'interfaces/examSessions';
import { PublicIntegrationAssistanceResponse } from 'interfaces/publicIntegrationAssistance';
import { PartialExamType } from 'interfaces/publicRegistration';
import { onExamDetailsPage } from 'tests/cypress/support/page-objects/examDetailsPage';
import { examSessions } from 'tests/msw/fixtures/examSession';

const intermediateExamSession = examSessions.exam_sessions.find(
  (es) =>
    es.id === 11 &&
    es.language_code === ExamLanguage.FIN &&
    es.level_code === ExamLevel.KESKI &&
    es.type === 'FULL',
);

if (!intermediateExamSession) {
  throw new Error('Expected a Finnish intermediate-level exam fixture');
}

// The fixtures have no full intermediate-level exam session, so make one.
const queueExamSession = {
  ...intermediateExamSession,
  available_registration_kind: RegistrationKind.Queue,
  partial_registration_kind: { ALL_PARTS: RegistrationKind.Queue },
} as ExamSessionResponse;

const readSpeakQueueExamSession = {
  ...queueExamSession,
  type: 'READ_SPEAK',
  partial_registration_kind: {
    READ: RegistrationKind.Queue,
    SPEAK: RegistrationKind.Queue,
  },
} as ExamSessionResponse;

const registrationId = 1337;

const texts = {
  infoBox: 'Sinulla on oikeus ilmoittautua maksutta yhteen (1) YKI-testiin.',
  infoBoxOtherPartialExam:
    'Jos ilmoittaudut tämän tutkintopäivän ja tämän järjestäjän toiseen osakokeeseen, niin se ilmoittautuminen on myös maksuton.',
  termsLoseFree:
    'Jos et osallistu testiin ja et peru ilmoittautumista, menetät maksuttoman ilmoittautumisen.',
  queuedPart1:
    'Kun olet lähettänyt ilmoittautumislomakkeen, saat sähköpostiisi vahvistuksen siitä, että olet ilmoittautunut jonoon.',
  freeQueuedPart2:
    'Jos saat paikan jonosta, ilmoittautumisesi vahvistetaan. Vahvistettu ilmoittautuminen kuluttaa maksuttoman ilmoittautumisen.',
  paidQueuedPart2:
    'Jos saat paikan YKI-testiin jonosta, saat siitä tiedon sähköpostilla. Seuraa sähköpostiasi aktiivisesti.',
  // Texts for the free advanced level registrations, which are used up one at a time.
  advancedLevelUsesOne: 'kuluttaa yhden maksuttoman ilmoittautumisen',
  advancedLevelLosesOne: 'menetät yhden maksuttoman ilmoittautumisen',
};

const openQueueRegistrationForm = (
  examSession: ExamSessionResponse,
  partialExamType: PartialExamType,
  integrationAssistance: PublicIntegrationAssistanceResponse,
) => {
  cy.useMswHandlers(
    http.post(APIEndpoints.IdentifyRegistration, () =>
      HttpResponse.json({
        is_strongly_identified: true,
        exam_session: examSession,
        registration_id: registrationId,
        registration_kind: RegistrationKind.Queue,
        partial_exam_type: partialExamType,
        user: {
          first_name: 'Teuvo',
          last_name: 'Testitapaus',
          ssn: '030594W903B',
          post_office: 'Helsinki',
          zip: '00100',
          street_address: 'Unioninkatu 1',
        },
      }),
    ),
    http.get(APIEndpoints.Registration, () =>
      HttpResponse.json({
        id: registrationId,
        kind: RegistrationKind.Queue,
        partial_exam_type: partialExamType,
        exam_session_id: examSession.id,
      }),
    ),
    http.post(APIEndpoints.PublicIntegrationAssistance, () =>
      HttpResponse.json(integrationAssistance),
    ),
  );

  cy.openExamSessionRegistrationForm(examSession.id, registrationId);
  onExamDetailsPage.isVisible();
};

const expectExamFee = (text: string) => {
  cy.contains('dt', /^Tutkintomaksu$/)
    .next('dd')
    .should('have.text', text);
};

describe('Free intermediate level queue registration', () => {
  it('shows the free registration texts for a whole exam', () => {
    openQueueRegistrationForm(queueExamSession, 'ALL_PARTS', {
      decision: 'FREE',
      freeRegistrationId: 1,
      otherPartialExamRegistered: false,
    });

    cy.contains(texts.infoBox).should('be.visible');
    cy.contains(texts.infoBoxOtherPartialExam).should('not.exist');
    expectExamFee('0 €');

    cy.contains('li', texts.termsLoseFree).should('be.visible');
    cy.findByRole('checkbox', {
      name: 'Hyväksyn ilmoittautumisen ehdot *',
    }).should('exist');

    cy.contains(texts.queuedPart1).should('be.visible');
    cy.contains(texts.freeQueuedPart2).should('be.visible');
    cy.contains(texts.paidQueuedPart2).should('not.exist');
    cy.contains(texts.advancedLevelUsesOne).should('not.exist');
    cy.contains(texts.advancedLevelLosesOne).should('not.exist');
  });

  it('shows the free registration texts and the other partial exam for a partial exam', () => {
    openQueueRegistrationForm(readSpeakQueueExamSession, 'READ', {
      decision: 'FREE',
      freeRegistrationId: 1,
      otherPartialExamRegistered: false,
    });

    cy.contains(texts.infoBox).should('be.visible');
    cy.contains(texts.infoBoxOtherPartialExam).should('be.visible');
    expectExamFee('0 €');

    cy.contains('li', texts.termsLoseFree).should('be.visible');
    cy.contains(texts.freeQueuedPart2).should('be.visible');
    cy.contains(texts.advancedLevelUsesOne).should('not.exist');
  });

  it('shows the paid queue texts when the person has no right to a free registration', () => {
    openQueueRegistrationForm(queueExamSession, 'ALL_PARTS', {
      decision: 'NOT_ELIGIBLE',
      otherPartialExamRegistered: false,
    });

    expectExamFee(`${queueExamSession.exam_fee} €`);
    cy.contains(texts.infoBox).should('not.exist');
    cy.contains(texts.termsLoseFree).should('not.exist');
    cy.contains(texts.queuedPart1).should('be.visible');
    cy.contains(texts.paidQueuedPart2).should('be.visible');
    cy.contains(texts.freeQueuedPart2).should('not.exist');
  });
});
