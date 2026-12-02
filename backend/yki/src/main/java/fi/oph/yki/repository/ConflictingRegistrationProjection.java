package fi.oph.yki.repository;

import fi.oph.yki.model.type.RegistrationState;

public interface ConflictingRegistrationProjection {
  Long getId();
  Long getExamSessionId();
  RegistrationState getState();
}
