package fi.oph.yki.repository;

import java.time.LocalDateTime;

public interface OpenRegistrationProjection {
  Long getId();
  Long getExamSessionId();
  LocalDateTime getExpiresAt();
}
