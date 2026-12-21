package fi.oph.yki.service;

import fi.oph.yki.repository.AbandonedRegistrationCleanupRepository;
import fi.oph.yki.repository.AbandonedRegistrationCleanupRepository.DeletedRegistration;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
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
    int skipped
  ) {}

  private final AbandonedRegistrationCleanupRepository repository;

  /** One batch commits independently; any failure rolls back both registration and identity deletions. */
  @Transactional(propagation = Propagation.REQUIRES_NEW, timeout = 30)
  public BatchResult cleanupBatch(final LocalDate today, final long afterId) {
    final List<Long> candidates = repository.findCandidateIds(today, afterId, BATCH_SIZE);
    if (candidates.isEmpty()) {
      return new BatchResult(afterId, 0, 0, 0, 0, 0);
    }

    repository.deleteDraftData(candidates);
    final List<DeletedRegistration> deleted = repository.deleteRegistrations(today, candidates);
    // A concurrent submission/date change must not leave a retained registration without its draft data.
    if (deleted.size() != candidates.size()) {
      throw new IllegalStateException("Cleanup eligibility changed; rolling back registration and draft deletions");
    }
    final List<Long> identityIds = deleted
      .stream()
      .map(DeletedRegistration::identityId)
      .filter(Objects::nonNull)
      .distinct()
      .sorted()
      .toList();
    final int identities = repository.deleteUnreferencedIdentities(identityIds);
    return new BatchResult(
      candidates.getLast(),
      candidates.size(),
      deleted.size(),
      identities,
      identityIds.size() - identities,
      candidates.size() - deleted.size()
    );
  }
}
