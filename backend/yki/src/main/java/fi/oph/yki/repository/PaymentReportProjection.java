package fi.oph.yki.repository;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * One row for each paid payment of a registration, or one row with no payment fields when the
 * registration has no paid payment.
 */
public interface PaymentReportProjection {
  Long getRegistrationId();
  String getRegistrationState();
  boolean getFreeRegistration();
  String getFrSource();
  Boolean getFrIsForeign();
  Boolean getFrMatriculationExam();
  Boolean getFrEb();
  Boolean getFrDia();
  Boolean getFrHigherEducationConcluded();
  Boolean getFrHigherEducationEnrolled();
  String getPersonOid();
  String getLastName();
  String getFirstName();
  String getEmail();
  LocalDateTime getPaidAt();
  String getReference();
  Long getExamSessionId();
  String getExamSessionType();
  String getPartialExamType();
  LocalDate getExamDate();
  LocalDate getOriginalExamDate();
  String getLanguageCode();
  String getLevelCode();
  String getOrganizerOid();
}
