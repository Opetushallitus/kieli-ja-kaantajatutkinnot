package fi.oph.yki.api.dto.clerk;

import java.math.BigDecimal;
import lombok.Builder;

@Builder
public record ClerkPaymentReportOrganizerSummaryDTO(
  String organizer,
  int registrationCount,
  BigDecimal organizerCompensation
) {}
