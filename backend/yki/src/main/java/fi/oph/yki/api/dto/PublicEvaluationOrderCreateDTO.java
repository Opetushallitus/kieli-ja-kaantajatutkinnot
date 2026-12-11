package fi.oph.yki.api.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import fi.oph.yki.model.type.Subtest;
import fi.oph.yki.util.StringUtil;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.Builder;
import lombok.NonNull;

@Builder
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record PublicEvaluationOrderCreateDTO(
  @NonNull @NotBlank @Size(max = 255) String firstNames,
  @NonNull @NotBlank @Size(max = 255) String lastName,
  @NonNull @NotBlank @Size(max = 255) String email,
  @NonNull @NotBlank @Size(max = 20) String birthdate,
  @NonNull @NotEmpty List<@NotNull Subtest> subtests
) {
  public PublicEvaluationOrderCreateDTO {
    firstNames = StringUtil.sanitize(firstNames);
    lastName = StringUtil.sanitize(lastName);
    email = StringUtil.sanitize(email);
    birthdate = StringUtil.sanitize(birthdate);
  }
}
