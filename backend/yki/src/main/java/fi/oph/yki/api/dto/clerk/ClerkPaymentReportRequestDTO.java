package fi.oph.yki.api.dto.clerk;

import jakarta.annotation.Nullable;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.List;
import lombok.Builder;

@Builder
public record ClerkPaymentReportRequestDTO(
  @NotNull LocalDate from,
  @NotNull LocalDate to,
  @Nullable List<String> organizers
) {}
