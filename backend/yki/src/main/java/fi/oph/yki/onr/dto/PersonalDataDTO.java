package fi.oph.yki.onr.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.util.List;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@JsonIgnoreProperties(ignoreUnknown = true)
public class PersonalDataDTO {

  @JsonProperty("oidHenkilo")
  private String oidHenkilo;

  @JsonProperty("oppijanumero")
  private String oppijanumero;

  @JsonProperty("yksiloity")
  private Boolean individualised;

  @JsonProperty("yksiloityVTJ")
  private Boolean individualisedVtj;

  @JsonProperty("hetu")
  private String identityNumber;

  @JsonProperty("sukunimi")
  private String lastName;

  @JsonProperty("syntymaaika")
  private LocalDate birthdate;
}
