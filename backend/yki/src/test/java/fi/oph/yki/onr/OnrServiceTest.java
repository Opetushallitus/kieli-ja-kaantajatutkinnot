package fi.oph.yki.onr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import fi.oph.yki.api.dto.PublicRegistrationFormDTO;
import fi.oph.yki.config.Constants;
import fi.oph.yki.onr.dto.PersonalDataDTO;
import fi.vm.sade.javautils.nio.cas.CasClient;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.asynchttpclient.Request;
import org.asynchttpclient.Response;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

public class OnrServiceTest {

  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

  private final CasClient casClient = mock(CasClient.class);

  private final OnrService onrService = new OnrService(casClient, "http://localhost");

  private static Response response(final HttpStatus status, final String body) {
    final Response response = mock(Response.class);
    when(response.getStatusCode()).thenReturn(status.value());
    when(response.getResponseBody()).thenReturn(body);

    return response;
  }

  private List<JsonNode> mockOnr(final Response... responses) throws Exception {
    final List<JsonNode> requestBodies = new ArrayList<>();
    final Iterator<Response> iterator = List.of(responses).iterator();
    when(casClient.executeBlocking(any()))
      .thenAnswer(invocation -> {
        final Request request = invocation.getArgument(0, Request.class);
        assertEquals("http://localhost/s2s/findOrCreateHenkiloPerustieto", request.getUrl());
        requestBodies.add(OBJECT_MAPPER.readTree(request.getStringData()));

        return iterator.next();
      });

    return requestBodies;
  }

  private static PublicRegistrationFormDTO.PublicRegistrationFormDTOBuilder form() {
    return PublicRegistrationFormDTO
      .builder()
      .firstName("Testi Matti")
      .lastName("Henkilö")
      .nationalities(List.of("246"))
      .certificateLang("fi")
      .examLang("fi")
      .birthdate("1990-01-01")
      .postOffice("Helsinki")
      .zip("00100")
      .streetAddress("Testikatu 1")
      .phoneNumber("+358401234567")
      .email("testi@example.com");
  }

  @Test
  public void testFindOrCreatePersonWithSsnSendsHetuAndTrustsFoundPerson() throws Exception {
    final List<JsonNode> requests = mockOnr(
      response(HttpStatus.OK, "{\"oidHenkilo\": \"1.1.1\", \"sukunimi\": \"Muu\"}")
    );

    final Optional<String> oid = onrService.findOrCreatePerson(form().ssn("010190-123a").build(), 1L);

    assertEquals(Optional.of("1.1.1"), oid);
    assertEquals(1, requests.size());
    assertEquals("010190-123A", requests.get(0).get("hetu").asText());
    assertFalse(requests.get(0).has("identifications"));
    assertFalse(requests.get(0).has("syntymaaika"));
  }

  @Test
  public void testFindOrCreatePersonSendsFormFields() throws Exception {
    final List<JsonNode> requests = mockOnr(response(HttpStatus.CREATED, "{\"oidHenkilo\": \"1.1.1\"}"));

    final Optional<String> oid = onrService.findOrCreatePerson(form().gender("").nativeLanguage("FI").build(), 1L);

    assertEquals(Optional.of("1.1.1"), oid);
    final JsonNode body = requests.get(0);
    assertEquals("Testi Matti", body.get("etunimet").asText());
    assertEquals("Testi", body.get("kutsumanimi").asText());
    assertEquals("Henkilö", body.get("sukunimi").asText());
    assertFalse(body.has("sukupuoli"));
    assertEquals("fi", body.get("asiointiKieli").get("kieliKoodi").asText());
    assertEquals("246", body.get("kansalaisuus").get(0).get("kansalaisuusKoodi").asText());
    assertEquals("fi", body.get("aidinkieli").get("kieliKoodi").asText());
    assertEquals("1990-01-01", body.get("syntymaaika").asText());
    assertFalse(body.has("hetu"));
  }

  @Test
  public void testFindOrCreatePersonUsesPreferredNameAsNickname() throws Exception {
    final List<JsonNode> requests = mockOnr(response(HttpStatus.CREATED, "{\"oidHenkilo\": \"1.1.1\"}"));

    onrService.findOrCreatePerson(form().preferredName("Matti").build(), 1L);

    assertEquals("Matti", requests.get(0).get("kutsumanimi").asText());
  }

  @Test
  public void testFindOrCreatePersonSearchesByEmailThenByNameAndBirthdate() throws Exception {
    final List<JsonNode> requests = mockOnr(
      response(HttpStatus.OK, "{\"oidHenkilo\": \"1.1.1\", \"syntymaaika\": \"1980-01-01\"}"),
      response(HttpStatus.OK, "{\"oidHenkilo\": \"2.2.2\", \"syntymaaika\": \"1990-01-01\"}")
    );

    final Optional<String> oid = onrService.findOrCreatePerson(form().build(), 1L);

    assertEquals(Optional.of("2.2.2"), oid);
    assertEquals(2, requests.size());
    assertEquals("oppijaToken", requests.get(0).get("identifications").get(0).get("idpEntityId").asText());
    assertEquals("testi@example.com", requests.get(0).get("identifications").get(0).get("identifier").asText());
    assertEquals("henkilö_testi_1990-01-01", requests.get(1).get("identifications").get(0).get("identifier").asText());
  }

  @Test
  public void testFindOrCreatePersonForcesCreationWithoutIdentifications() throws Exception {
    final List<JsonNode> requests = mockOnr(
      response(HttpStatus.OK, "{\"oidHenkilo\": \"1.1.1\", \"syntymaaika\": \"1980-01-01\"}"),
      response(HttpStatus.OK, "{\"oidHenkilo\": \"2.2.2\", \"syntymaaika\": \"1981-01-01\"}"),
      response(HttpStatus.CREATED, "{\"oidHenkilo\": \"3.3.3\"}")
    );

    final Optional<String> oid = onrService.findOrCreatePerson(form().build(), 1L);

    assertEquals(Optional.of("3.3.3"), oid);
    assertEquals(3, requests.size());
    assertFalse(requests.get(2).has("identifications"));
  }

  @Test
  public void testFindOrCreatePersonReturnsLastMismatchWhenAttemptsAreExhausted() throws Exception {
    mockOnr(
      response(HttpStatus.OK, "{\"oidHenkilo\": \"1.1.1\", \"syntymaaika\": \"1980-01-01\"}"),
      response(HttpStatus.OK, "{\"oidHenkilo\": \"2.2.2\", \"syntymaaika\": \"1981-01-01\"}"),
      response(HttpStatus.OK, "{\"oidHenkilo\": \"3.3.3\", \"syntymaaika\": \"1982-01-01\"}")
    );

    final Optional<String> oid = onrService.findOrCreatePerson(form().build(), 1L);

    assertEquals(Optional.of("3.3.3"), oid);
  }

  @Test
  public void testFindOrCreatePersonStopsOnErrorStatus() throws Exception {
    final List<JsonNode> requests = mockOnr(response(HttpStatus.INTERNAL_SERVER_ERROR, ""));

    final Optional<String> oid = onrService.findOrCreatePerson(form().build(), 1L);

    assertEquals(Optional.empty(), oid);
    assertEquals(1, requests.size());
  }

  @Test
  public void testFindOrCreatePersonByIdentityNumberSendsHetuAndNames() throws Exception {
    final List<JsonNode> requests = mockOnr(response(HttpStatus.CREATED, "{\"oidHenkilo\": \"1.1.1\"}"));

    final Optional<String> oid = onrService.findOrCreatePersonByIdentityNumber("Testi Matti", "Henkilö", "010190-123a");

    assertEquals(Optional.of("1.1.1"), oid);
    assertEquals(1, requests.size());
    final JsonNode body = requests.get(0);
    assertEquals("010190-123A", body.get("hetu").asText());
    assertEquals("Testi Matti", body.get("etunimet").asText());
    assertEquals("Testi", body.get("kutsumanimi").asText());
    assertEquals("Henkilö", body.get("sukunimi").asText());
    assertFalse(body.has("identifications"));
  }

  @Test
  public void testFindOrCreatePersonByIdentityNumberReturnsFoundPerson() throws Exception {
    mockOnr(response(HttpStatus.OK, "{\"oidHenkilo\": \"1.1.2\"}"));

    assertEquals(
      Optional.of("1.1.2"),
      onrService.findOrCreatePersonByIdentityNumber("Testi", "Henkilö", "010190-123A")
    );
  }

  @Test
  public void testFindOrCreatePersonByIdentityNumberReturnsEmptyOnErrorStatus() throws Exception {
    mockOnr(response(HttpStatus.INTERNAL_SERVER_ERROR, ""));

    assertEquals(Optional.empty(), onrService.findOrCreatePersonByIdentityNumber("Testi", "Henkilö", "010190-123A"));
  }

  @Test
  public void testRequestDoesNotCarryEarlierRequestBody() throws Exception {
    final Iterator<Response> responses = List
      .of(
        response(HttpStatus.CREATED, "{\"oidHenkilo\": \"1.1.1\"}"),
        response(HttpStatus.OK, "{\"oidHenkilo\": \"1.1.1\"}")
      )
      .iterator();
    final List<Request> requests = new ArrayList<>();
    when(casClient.executeBlocking(any()))
      .thenAnswer(invocation -> {
        requests.add(invocation.getArgument(0, Request.class));

        return responses.next();
      });

    onrService.findOrCreatePerson(form().build(), 1L);
    onrService.getPersonalData("1.1.1");

    final Request request = requests.get(1);
    assertEquals("http://localhost/henkilo/1.1.1", request.getUrl());
    assertNull(request.getStringData());
    assertEquals(MediaType.APPLICATION_JSON_VALUE, request.getHeaders().get("Accept"));
    assertEquals(MediaType.APPLICATION_JSON_VALUE, request.getHeaders().get("Content-Type"));
    assertEquals(Constants.CALLER_ID, request.getHeaders().get("Caller-Id"));
  }

  @Test
  public void testListMasterPersonsByOids() throws Exception {
    final Response response = response(
      HttpStatus.OK,
      """
      {
        "1.2.3.4.5": {
          "oidHenkilo": "1.2.3.4.9",
          "oppijanumero": "1.2.3.4.9",
          "yksiloity": false,
          "yksiloityVTJ": true,
          "etunimet": "Testi"
        }
      }
      """
    );
    final List<Request> requests = new ArrayList<>();
    when(casClient.executeBlocking(any()))
      .thenAnswer(invocation -> {
        requests.add(invocation.getArgument(0, Request.class));

        return response;
      });

    final Map<String, PersonalDataDTO> persons = onrService.listMasterPersonsByOids(List.of("1.2.3.4.5"));

    final Request request = requests.get(0);
    assertEquals("http://localhost/henkilo/masterHenkilosByOidList", request.getUrl());
    assertEquals("POST", request.getMethod());
    assertEquals("[\"1.2.3.4.5\"]", request.getStringData());

    assertEquals(1, persons.size());
    final PersonalDataDTO person = persons.get("1.2.3.4.5");
    assertEquals("1.2.3.4.9", person.getOidHenkilo());
    assertEquals("1.2.3.4.9", person.getOppijanumero());
    assertEquals(false, person.getIndividualised());
    assertEquals(true, person.getIndividualisedVtj());
  }

  @Test
  public void testListMasterPersonsByOidsThrowsOnErrorStatus() throws Exception {
    final Response response = response(HttpStatus.INTERNAL_SERVER_ERROR, "");
    when(casClient.executeBlocking(any())).thenReturn(response);

    assertThrows(RuntimeException.class, () -> onrService.listMasterPersonsByOids(List.of("1.2.3.4.5")));
  }
}
