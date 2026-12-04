package fi.oph.yki.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(
  name = "organizer_compensation_rate",
  uniqueConstraints = @UniqueConstraint(columnNames = { "schedule_id", "language_code", "level_code" })
)
public class OrganizerCompensationRate {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  @Column(nullable = false)
  private long id;

  @NotNull
  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "schedule_id", nullable = false)
  private OrganizerCompensationSchedule schedule;

  @NotNull
  @Column(name = "language_code", nullable = false, length = 3)
  private String languageCode;

  @NotNull
  @Column(name = "level_code", nullable = false, length = 5)
  private String levelCode;

  @NotNull
  @PositiveOrZero
  @Column(name = "full_exam", nullable = false, precision = 12, scale = 2)
  private BigDecimal fullExam;

  @NotNull
  @PositiveOrZero
  @Column(nullable = false, precision = 12, scale = 2)
  private BigDecimal read;

  @NotNull
  @PositiveOrZero
  @Column(nullable = false, precision = 12, scale = 2)
  private BigDecimal listen;

  @NotNull
  @PositiveOrZero
  @Column(nullable = false, precision = 12, scale = 2)
  private BigDecimal write;

  @NotNull
  @PositiveOrZero
  @Column(nullable = false, precision = 12, scale = 2)
  private BigDecimal speak;
}
