class ClerkPaymentReportPage {
  elements = {
    downloadButton: () => cy.contains('button', 'Muodosta raportti (.xlsx)'),
    organizerInput: () => cy.get('#payment-report-filter-organizer'),
    organizerOption: (name: string) => cy.findByRole('option', { name }),
  };

  // The option list stays open after a choice and covers the download button.
  selectOrganizer(name: string) {
    this.elements.organizerInput().click();
    this.elements.organizerOption(name).click();
    this.elements.organizerInput().type('{esc}');
  }

  clickDownloadButton() {
    this.elements.downloadButton().click();
  }

  expectDownloadButtonEnabled() {
    this.elements.downloadButton().should('not.be.disabled');
  }
}

export const onClerkPaymentReportPage = new ClerkPaymentReportPage();
