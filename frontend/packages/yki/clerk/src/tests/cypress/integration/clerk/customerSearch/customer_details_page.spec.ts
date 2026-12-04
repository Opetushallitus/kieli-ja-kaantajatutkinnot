import { AppLanguage } from 'shared/enums';
import { DateUtils } from 'shared/utils';

import { onClerkCustomerDetailsPage } from 'tests/cypress/support/page-objects/clerkCustomerDetailsPage';
import { onToast } from 'tests/cypress/support/page-objects/toast';
import { customerDetails } from 'tests/msw/fixtures/customerDetails';

describe('ClerkCustomerDetailsPage', () => {
  before(() => {
    DateUtils.setDayjsLocale(AppLanguage.Finnish);
  });

  it('shows user details correctly', () => {
    const oid = '1.2.246.562.24.82364099322';
    cy.openClerkCustomerDetailsPage(oid);
    onClerkCustomerDetailsPage.isVisible(oid);
    onClerkCustomerDetailsPage.expectDetailsVisible(oid);

    // headers
    onClerkCustomerDetailsPage.expectRegisteredTableHeadersVisible();
    onClerkCustomerDetailsPage.expectedQueuedTableHeadersVisible();
    onClerkCustomerDetailsPage.expectPastTableHeadersVisible();

    // Some data
    const registeredTableBody =
      onClerkCustomerDetailsPage.elements.registeredTableBody;
    registeredTableBody().should('have.length', 4);
    registeredTableBody()
      .first() // first row
      .find('td')
      .first() // first column
      .should('have.text', '1.9.2035');

    const queuedTableBody = onClerkCustomerDetailsPage.elements.queuedTableBody;

    queuedTableBody().should('have.length', 4);

    const pastTableBody = onClerkCustomerDetailsPage.elements.pastTableBody;
    pastTableBody().should('have.length', 5);

    const expectedPastRegistrations = [
      { status: 'Ei Maksanut', registrationDate: '6.5.2015' },
      { status: 'Peruttu', registrationDate: '6.5.2015' },
      { status: 'Erääntynyt', registrationDate: '6.5.2015' },
      { status: 'Maksanut1.6.2015', registrationDate: '1.6.2015' },
      { status: 'Maksanut ja peruttu', registrationDate: '2.6.2015' },
    ];
    expectedPastRegistrations.forEach(({ status, registrationDate }, index) => {
      pastTableBody().eq(index).find('td').eq(3).should('have.text', status);
      pastTableBody()
        .eq(index)
        .find('td')
        .eq(4)
        .should('have.text', registrationDate);
    });
  });

  it('shows birthday and user details correctly, when user has no SSN or exams', () => {
    const oid = '1.2.246.562.24.82364099323';
    cy.openClerkCustomerDetailsPage(oid);
    onClerkCustomerDetailsPage.isVisible(oid);
    onClerkCustomerDetailsPage.expectDetailsVisible(oid);

    cy.findByText('Syntymäaika').next().should('have.text', '1.1.1970');
    cy.findByText('Hetu').should('not.exist');

    // expect exam data is empty

    // Ilmoittautumiset
    cy.findAllByText('Ilmoittautumiset').should('be.visible');
    cy.findAllByText('Ei tulevia ilmoittautumisia').should('be.visible');

    // Jonossa
    cy.findAllByText('Jonossa').should('be.visible');
    cy.findAllByText('Ei jonotuspaikkoja').should('be.visible');

    // Menneet tutkintotilaisuudet
    cy.findAllByText('Menneet tutkintotilaisuudet').should('be.visible');
    cy.findAllByText(
      'Ei menneitä tutkintorilaisuuksia viimeisen 365 päivän ajalta',
    ).should('be.visible');
  });

  it('can edit customer contact information', () => {
    const oid = '1.2.246.562.24.82364099322';
    cy.openClerkCustomerDetailsPage(oid);
    onClerkCustomerDetailsPage.isVisible(oid);

    onClerkCustomerDetailsPage.clickEditContactButton();

    const newValues = {
      email: 'new.email@example.com',
      phoneNumber: '+358 501112233',
      streetAddress: 'Uusi katu 456',
      zip: '00100',
      postOffice: 'Helsinki',
    };

    const modal = () => cy.get('.custom-modal');

    modal().find('input').eq(0).clear().type(newValues.email);
    modal().find('input').eq(1).clear().type(newValues.email);
    modal().find('input').eq(2).clear().type(newValues.phoneNumber);
    modal().find('input').eq(3).clear().type(newValues.streetAddress);
    modal().find('input').eq(4).clear().type(newValues.zip);
    modal().find('input').eq(5).clear().type(newValues.postOffice);

    cy.findByText('Tallenna tiedot').click();

    onToast.expectText('Muutosten tallentaminen onnistui');

    onClerkCustomerDetailsPage.expectContactDetailsVisible(newValues);
  });

  it('shows the red icon with a popover link to ONR for a person who is not individualised', () => {
    const oid = '1.2.246.562.24.82364099324';
    cy.openClerkCustomerDetailsPage(oid);
    onClerkCustomerDetailsPage.isVisible(oid);

    cy.findByRole('link', { name: oid }).should('not.exist');
    cy.findByRole('button', { name: 'Oppijaa ei ole yksilöity' }).click();
    cy.findByRole('link', { name: 'oppijanumerorekisterissä' }).should(
      'have.attr',
      'href',
      `https://virkailija.untuvaopintopolku.fi/henkilo-ui/oppija/${oid}?permissionCheckService=YKI`,
    );
  });

  it('opens the same popover from the OID of a person who is not individualised', () => {
    const oid = '1.2.246.562.24.82364099324';
    cy.openClerkCustomerDetailsPage(oid);
    onClerkCustomerDetailsPage.isVisible(oid);

    cy.findByRole('button', { name: oid }).click();
    cy.findByRole('heading', { name: 'Oppijaa ei ole yksilöity' }).should(
      'be.visible',
    );
    cy.findByRole('link', { name: 'oppijanumerorekisterissä' }).should(
      'have.attr',
      'href',
      `https://virkailija.untuvaopintopolku.fi/henkilo-ui/oppija/${oid}?permissionCheckService=YKI`,
    );
  });

  it('shows no red icon for an individualised person or a person without registrations', () => {
    const individualisedOid = '1.2.246.562.24.82364099322';
    cy.openClerkCustomerDetailsPage(individualisedOid);
    onClerkCustomerDetailsPage.isVisible(individualisedOid);
    cy.findByRole('button', { name: 'Oppijaa ei ole yksilöity' }).should(
      'not.exist',
    );
    cy.findByRole('button', { name: individualisedOid }).should('not.exist');

    const noRegistrationsOid = '1.2.246.562.24.82364099323';
    cy.openClerkCustomerDetailsPage(noRegistrationsOid);
    onClerkCustomerDetailsPage.isVisible(noRegistrationsOid);
    cy.findByRole('button', { name: 'Oppijaa ei ole yksilöity' }).should(
      'not.exist',
    );
    cy.findByRole('button', { name: noRegistrationsOid }).should('not.exist');
  });

  it('shows user details correctly, when user has no contact information', () => {
    const oid = '1.2.246.562.24.82364099324';
    const details = customerDetails.find((cd) => cd.person.oid === oid);
    if (!details) {
      throw new Error(`Could not find customerDetails with oid '${oid}'.`);
    }
    const ssn = details.person.ssn;
    if (!ssn) {
      throw new Error(`Could not find SSN for customer with oid '${oid}'.`);
    }

    cy.openClerkCustomerDetailsPage(oid);
    onClerkCustomerDetailsPage.isVisible(oid);

    cy.findByText(ssn).should('be.visible');
    cy.findByText(details.person.oid).should('be.visible');

    cy.findByText('Suomi').should('be.visible');

    // find the whole details, by person's ssn
    // then get it's ancestor divs
    // The nearest div (same where the ssn exists) is first
    // save it as 'personDetailsContainer'
    cy.findByText(ssn).parents('div').first().as('personDetailsContainer');

    // get 'person_details', the assert if it has 6 divs.
    cy.get('@personDetailsContainer').find('> div').should('have.length', 6);

    // ensure puhelinnumero is empty
    cy.get('@personDetailsContainer')
      .find('> div')
      .eq(3)
      .should('have.text', '');

    // ensure osoite is empty
    cy.get('@personDetailsContainer')
      .find('> div')
      .eq(4)
      .should('have.text', '');

    // ensure sähköposti is empty
    cy.get('@personDetailsContainer')
      .find('> div')
      .eq(5)
      .should('have.text', '');
  });
});
