package fi.oph.yki.service;

import fi.oph.yki.repository.AbandonedRegistrationCleanupRepository;
import fi.oph.yki.repository.AbandonedRegistrationCleanupRepository.Candidate;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AbandonedRegistrationCleanupService {

  public static final int BATCH_SIZE = 100;

  public record BatchResult(
    long lastId,
    int inspected,
    int registrations,
    int identities,
    int retainedIdentities,
    int loginLinks,
    int paymentLinks,
    int freeRegistrations,
    int changeEvents,
    int releasedTickets,
    int skipped
  ) {}

  private final AbandonedRegistrationCleanupRepository repository;

  /** One batch commits independently; any failure rolls back all its dependent-row changes. */
  @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = 30)
  public BatchResult cleanupBatch(final LocalDate today, final long afterId) {
    final List<Candidate> candidates = repository.lockCandidates(today, afterId, BATCH_SIZE);
    if (candidates.isEmpty()) {
      return new BatchResult(afterId, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    final Set<Long> inconsistent = repository.findInconsistentRegistrations(
      candidates.stream().map(Candidate::id).toList()
    );
    final List<Candidate> removable = candidates.stream().filter(c -> !inconsistent.contains(c.id())).toList();
    final long lastId = candidates.getLast().id();
    if (removable.isEmpty()) {
      return new BatchResult(lastId, candidates.size(), 0, 0, 0, 0, 0, 0, 0, 0, inconsistent.size());
    }

    final List<Long> ids = removable.stream().map(Candidate::id).toList();
    final List<Long> identityIds = removable
      .stream()
      .map(Candidate::identityId)
      .filter(Objects::nonNull)
      .distinct()
      .sorted()
      .toList();
    repository.lockIdentities(identityIds);
    final int loginLinks = repository.deleteLoginLinks(ids);
    final int paymentLinks = repository.deletePaymentLinks(ids);
    final int tickets = repository.releaseTickets(ids);
    final int events = repository.deleteChangeEvents(ids);
    final int freeRegistrations = repository.deleteFreeRegistrations(ids);
    final int registrations = repository.deleteRegistrations(ids);
    final int identities = repository.deleteUnreferencedIdentities(identityIds);
    return new BatchResult(
      lastId,
      candidates.size(),
      registrations,
      identities,
      identityIds.size() - identities,
      loginLinks,
      paymentLinks,
      freeRegistrations,
      events,
      tickets,
      inconsistent.size()
    );
  }
}
