package fi.oph.yki.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fi.oph.yki.Factory;
import fi.oph.yki.PostgresTestcontainerConfig;
import fi.oph.yki.model.Evaluation;
import fi.oph.yki.model.EvaluationOrder;
import fi.oph.yki.model.EvaluationPayment;
import fi.oph.yki.model.ExamDate;
import fi.oph.yki.model.ExamDateLanguage;
import jakarta.annotation.Resource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

@DataJpaTest
@ActiveProfiles("test-postgres")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestcontainerConfig.class)
class EvaluationPaymentRepositoryTest {

  @Resource
  private EvaluationPaymentRepository evaluationPaymentRepository;

  @Resource
  private TestEntityManager entityManager;

  private EvaluationPayment persistPayment() {
    final ExamDate examDate = Factory.examDate();
    entityManager.persist(examDate);
    final ExamDateLanguage examDateLanguage = Factory.examDateLanguage(examDate);
    entityManager.persist(examDateLanguage);
    final Evaluation evaluation = Factory.evaluation(examDate, examDateLanguage);
    entityManager.persist(evaluation);
    final EvaluationOrder evaluationOrder = Factory.evaluationOrder(evaluation);
    entityManager.persist(evaluationOrder);
    final EvaluationPayment evaluationPayment = Factory.evaluationPayment(evaluationOrder);
    entityManager.persist(evaluationPayment);
    entityManager.flush();
    entityManager.clear();

    return evaluationPayment;
  }

  @Test
  public void testFindWithLockingByTransactionIdReturnsPayment() {
    final EvaluationPayment evaluationPayment = persistPayment();

    final EvaluationPayment found = evaluationPaymentRepository
      .findWithLockingByTransactionId(evaluationPayment.getTransactionId())
      .orElseThrow();

    assertEquals(evaluationPayment.getId(), found.getId());
    assertEquals(evaluationPayment.getEvaluationOrder().getId(), found.getEvaluationOrder().getId());
  }

  @Test
  public void testFindWithLockingByUnknownTransactionIdIsEmpty() {
    persistPayment();

    assertTrue(evaluationPaymentRepository.findWithLockingByTransactionId("unknown").isEmpty());
  }

  @Test
  public void testNextOrderNumberSuffixIncreases() {
    final long first = evaluationPaymentRepository.getNextOrderNumberSuffix();
    final long second = evaluationPaymentRepository.getNextOrderNumberSuffix();

    assertTrue(second > first);
  }
}
