package fi.oph.yki.repository;

import fi.oph.yki.model.EvaluationPayment;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface EvaluationPaymentRepository extends JpaRepository<EvaluationPayment, Long> {
  // Paytrail calls the success URL from both the browser redirect and the server callback, so the
  // row is locked to send the confirmation emails only once
  @Query(
    value = "SELECT * FROM evaluation_payment_new p WHERE p.transaction_id = :transactionId FOR UPDATE",
    nativeQuery = true
  )
  Optional<EvaluationPayment> findWithLockingByTransactionId(@Param("transactionId") String transactionId);

  Optional<EvaluationPayment> findByTransactionId(String transactionId);

  @Query(value = "SELECT nextval('payment_order_number_seq')", nativeQuery = true)
  long getNextOrderNumberSuffix();
}
