package fi.oph.yki.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "organizer_compensation_schedule")
public class OrganizerCompensationSchedule {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  @Column(nullable = false)
  private long id;

  @NotNull
  @Column(name = "effective_from", nullable = false, unique = true)
  private LocalDate effectiveFrom;

  @OneToMany(mappedBy = "schedule")
  private List<OrganizerCompensationRate> rates = new ArrayList<>();
}
