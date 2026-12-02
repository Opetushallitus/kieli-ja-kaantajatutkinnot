package fi.oph.yki.api.dto.clerk;

import lombok.Builder;

@Builder
public record ClerkCustomerPersonDTO(
  String firstName,
  String lastName,
  String ssn,
  String birthdate,
  String oid,
  // The UI shows the "not individualised" icon when this is true.
  boolean notIndividualised,
  // The person in the ONR UI (henkilo-ui). Null when the user gets no link.
  String onrUrl,
  String nationalityCode,
  String phoneNumber,
  String streetAddress,
  String postOffice,
  String zip,
  String email
) {}
