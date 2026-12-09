import { http, HttpResponse } from 'msw';

import { APIEndpoints } from 'enums/api';
import { onClerkPaymentReportPage } from 'tests/cypress/support/page-objects/clerkPaymentReportPage';
import { onToast } from 'tests/cypress/support/page-objects/toast';

const organizerName = 'Taitotalo';
const organizerOid = '1.2.246.562.10.28646781493';

describe('ClerkPaymentReportPage', () => {
  let requestedParams: URLSearchParams | undefined;

  beforeEach(() => {
    requestedParams = undefined;
    cy.useMswHandlers(
      http.get(APIEndpoints.ClerkPaymentReportExcel, ({ request }) => {
        requestedParams = new URL(request.url).searchParams;

        return new HttpResponse(new Blob(['mock-excel-content']), {
          status: 200,
        });
      }),
    );
    cy.openClerkPaymentReportPage();
  });

  it('should request the report for all organizers by default', () => {
    onClerkPaymentReportPage.clickDownloadButton();

    cy.wrap(null).should(() => {
      expect(requestedParams?.get('from')).to.equal('2022-08-01');
      expect(requestedParams?.get('to')).to.equal('2022-08-31');
      expect(requestedParams?.getAll('organizers')).to.deep.equal([]);
    });
    onClerkPaymentReportPage.expectDownloadButtonEnabled();
    onToast.expectNotExist();
  });

  it('should request the report for the selected organizer', () => {
    onClerkPaymentReportPage.selectOrganizer(organizerName);
    onClerkPaymentReportPage.clickDownloadButton();

    cy.wrap(null).should(() => {
      expect(requestedParams?.getAll('organizers')).to.deep.equal([
        organizerOid,
      ]);
    });
    onClerkPaymentReportPage.expectDownloadButtonEnabled();
    onToast.expectNotExist();
  });

  it('should show a download error and allow retry after a network failure', () => {
    cy.useMswHandlers(
      http.get(APIEndpoints.ClerkPaymentReportExcel, () =>
        HttpResponse.error(),
      ),
    );
    onClerkPaymentReportPage.clickDownloadButton();

    onToast.expectText('Raportin luominen epäonnistui');
    onClerkPaymentReportPage.expectDownloadButtonEnabled();
  });
});
