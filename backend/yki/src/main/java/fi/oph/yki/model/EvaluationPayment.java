package fi.oph.yki.model;

import fi.oph.yki.model.type.PaymentState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcType;
import org.hibernate.dialect.PostgreSQLEnumJdbcType;

@Getter
@Setter
@Entity
@Table(name = "evaluation_payment_new")
public class EvaluationPayment {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  @Column(name = "id", nullable = false)
  private long id;

  @Enumerated(EnumType.STRING)
  @Column(name = "state", nullable = false)
  @JdbcType(PostgreSQLEnumJdbcType.class)
  private PaymentState state;

  @OneToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "evaluation_order_id", nullable = false, unique = true)
  private EvaluationOrder evaluationOrder;

  @Column(name = "amount", nullable = false)
  private BigDecimal amount;

  @Column(name = "reference", nullable = false, unique = true)
  private String reference;

  @Column(name = "transaction_id", nullable = false, unique = true)
  private String transactionId;

  @Column(name = "href", nullable = false, unique = true)
  private String href;

  @Column(name = "paid_at")
  private LocalDateTime paidAt;

  @Column(name = "created")
  private LocalDateTime createdAt;

  @Column(name = "modified")
  private LocalDateTime modifiedAt;
}
