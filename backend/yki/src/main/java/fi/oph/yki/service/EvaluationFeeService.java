package fi.oph.yki.service;

import fi.oph.yki.model.type.Subtest;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/**
 * Evaluation fees per subtest from configuration, as the legacy backend's evaluation
 * {@code payment-config :amount}.
 */
@Service
public class EvaluationFeeService {

  private final Map<Subtest, BigDecimal> fees = new EnumMap<>(Subtest.class);

  // Required rather than defaulted, as in ExamFeeService
  public EvaluationFeeService(final Environment environment) {
    for (final Subtest subtest : Subtest.values()) {
      fees.put(
        subtest,
        environment.getRequiredProperty("app.evaluation-fee." + subtest.name().toLowerCase(), BigDecimal.class)
      );
    }
  }

  public BigDecimal evaluationFee(final Subtest subtest) {
    return fees.get(subtest);
  }
}
