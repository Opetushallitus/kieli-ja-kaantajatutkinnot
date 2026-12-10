package fi.oph.yki.scheduled;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import fi.oph.yki.repository.RegistrationRepository;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

class RegistrationStateScheduledTaskTest {

  private RegistrationRepository registrationRepository;
  private RegistrationStateScheduledTask task;

  @BeforeEach
  void setup() {
    registrationRepository = Mockito.mock(RegistrationRepository.class);
    Mockito.when(registrationRepository.expireNotSubmitted()).thenReturn(List.of(1L));
    Mockito.when(registrationRepository.expireNotPaid()).thenReturn(List.of());
    Mockito.when(registrationRepository.expireQueue()).thenReturn(List.of(2L, 3L));
    task = new RegistrationStateScheduledTask(registrationRepository);
  }

  @Test
  void doesNothingWhenDisabled() {
    ReflectionTestUtils.setField(task, "enabled", false);

    task.expireRegistrations();

    Mockito.verifyNoInteractions(registrationRepository);
  }

  @Test
  void expiresAllThreeKindsWhenEnabled() {
    ReflectionTestUtils.setField(task, "enabled", true);

    task.expireRegistrations();

    Mockito.verify(registrationRepository).expireNotSubmitted();
    Mockito.verify(registrationRepository).expireNotPaid();
    Mockito.verify(registrationRepository).expireQueue();
  }

  @Test
  void doesNotThrowWhenExpiryFails() {
    ReflectionTestUtils.setField(task, "enabled", true);
    Mockito.when(registrationRepository.expireNotSubmitted()).thenThrow(new RuntimeException("database down"));

    assertDoesNotThrow(task::expireRegistrations);
  }
}
