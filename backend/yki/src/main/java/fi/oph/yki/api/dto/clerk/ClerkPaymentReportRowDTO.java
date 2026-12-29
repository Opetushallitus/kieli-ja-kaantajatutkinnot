package fi.oph.yki.api.dto.clerk;

import fi.oph.yki.model.type.RegistrationState;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import lombok.Builder;

@Builder
public record ClerkPaymentReportRowDTO(
  String organizer,
  String lastName,
  String firstName,
  String email,
  List<RegistrationState> registrationStates,
  String paidAt,
  LocalDate examDate,
  LocalDate originalExamDate,
  String examLanguage,
  String examLevel,
  int partialExamRead,
  int partialExamListen,
  int partialExamSpeak,
  int partialExamWrite,
  String reference,
  BigDecimal organizerCompensation,
  String frSource,
  Boolean frIsForeign,
  Boolean frMatriculationExam,
  Boolean frEb,
  Boolean frDia,
  Boolean frHigherEducationConcluded,
  Boolean frHigherEducationEnrolled
) {}
