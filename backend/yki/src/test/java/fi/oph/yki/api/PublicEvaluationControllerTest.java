package fi.oph.yki.api;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import fi.oph.yki.api.dto.PublicEvaluationOrderCreatedDTO;
import fi.oph.yki.api.dto.PublicEvaluationOrderDTO;
import fi.oph.yki.api.dto.PublicEvaluationPeriodDTO;
import fi.oph.yki.config.ControllerExceptionAdvice;
import fi.oph.yki.model.type.AppLocale;
import fi.oph.yki.model.type.Subtest;
import fi.oph.yki.service.PublicEvaluationService;
import fi.oph.yki.util.exception.APIException;
import fi.oph.yki.util.exception.APIExceptionType;
import fi.oph.yki.util.exception.NotFoundException;
import jakarta.annotation.Resource;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(PublicEvaluationController.class)
@Import(ControllerExceptionAdvice.class)
@TestPropertySource(properties = "app.v2.enabled=true")
@WithMockUser
class PublicEvaluationControllerTest {

  private static final String BASE_URL = "/v2/api/public/evaluation";
  private static final String STATUS_URL = "https://foo.bar/yki/tarkistusarviointi/maksu/tila";
  private static final String SUCCESS_URL = STATUS_URL + "?status=payment-success&lang=sv&id=7";
  private static final String CANCEL_URL = STATUS_URL + "?status=payment-cancel&lang=en&id=7";
  private static final String ERROR_URL = STATUS_URL + "?status=payment-error&lang=fi";

  @Resource
  private MockMvc mockMvc;

  @MockitoBean
  private PublicEvaluationService publicEvaluationService;

  @Test
  public void testEvaluationPeriods() throws Exception {
    final PublicEvaluationPeriodDTO period = PublicEvaluationPeriodDTO
      .builder()
      .id(19L)
      .examDate(LocalDate.of(2026, 10, 15))
      .languageCode("fin")
      .levelCode("PERUS")
      .evaluationStartDate(LocalDate.of(2026, 10, 20))
      .evaluationEndDate(LocalDate.of(2026, 11, 5))
      .open(true)
      .build();

    when(publicEvaluationService.getUpcomingEvaluationPeriods()).thenReturn(List.of(period));

    mockMvc
      .perform(get(BASE_URL))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.evaluation_periods").isArray())
      .andExpect(jsonPath("$.evaluation_periods[0].id").value(19))
      .andExpect(jsonPath("$.evaluation_periods[0].exam_date").value("2026-10-15"))
      .andExpect(jsonPath("$.evaluation_periods[0].language_code").value("fin"))
      .andExpect(jsonPath("$.evaluation_periods[0].level_code").value("PERUS"))
      .andExpect(jsonPath("$.evaluation_periods[0].evaluation_start_date").value("2026-10-20"))
      .andExpect(jsonPath("$.evaluation_periods[0].evaluation_end_date").value("2026-11-05"))
      .andExpect(jsonPath("$.evaluation_periods[0].open").value(true));
  }

  @Test
  public void testNoEvaluationPeriodsReturnsEmptyArray() throws Exception {
    when(publicEvaluationService.getUpcomingEvaluationPeriods()).thenReturn(List.of());

    mockMvc
      .perform(get(BASE_URL))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.evaluation_periods").isArray())
      .andExpect(jsonPath("$.evaluation_periods").isEmpty());
  }

  @Test
  public void testEvaluationPeriodById() throws Exception {
    final PublicEvaluationPeriodDTO period = PublicEvaluationPeriodDTO
      .builder()
      .id(19L)
      .examDate(LocalDate.of(2026, 10, 15))
      .languageCode("fin")
      .levelCode("PERUS")
      .evaluationStartDate(LocalDate.of(2026, 10, 20))
      .evaluationEndDate(LocalDate.of(2026, 11, 5))
      .open(true)
      .build();

    when(publicEvaluationService.getEvaluationPeriod(19L)).thenReturn(period);

    mockMvc
      .perform(get(BASE_URL + "/19"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.id").value(19))
      .andExpect(jsonPath("$.exam_date").value("2026-10-15"))
      .andExpect(jsonPath("$.language_code").value("fin"))
      .andExpect(jsonPath("$.level_code").value("PERUS"))
      .andExpect(jsonPath("$.evaluation_start_date").value("2026-10-20"))
      .andExpect(jsonPath("$.evaluation_end_date").value("2026-11-05"))
      .andExpect(jsonPath("$.open").value(true));
  }

  @Test
  public void testUnknownEvaluationPeriodReturnsNotFound() throws Exception {
    when(publicEvaluationService.getEvaluationPeriod(404L)).thenThrow(new NotFoundException("Evaluation not found"));

    mockMvc.perform(get(BASE_URL + "/404")).andExpect(status().isNotFound());
  }

  @Test
  public void testNonNumericEvaluationPeriodIdReturnsNotFound() throws Exception {
    mockMvc.perform(get(BASE_URL + "/abc")).andExpect(status().isNotFound());
  }

  @Test
  public void testEvaluationOrderById() throws Exception {
    final PublicEvaluationOrderDTO order = PublicEvaluationOrderDTO
      .builder()
      .id(19L)
      .languageCode("fin")
      .levelCode("PERUS")
      .examDate(LocalDate.of(2026, 10, 15))
      .subtests(List.of(Subtest.READING, Subtest.SPEAKING))
      .build();

    when(publicEvaluationService.getEvaluationOrder(19L)).thenReturn(order);

    mockMvc
      .perform(get(BASE_URL + "/order/19"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.id").value(19))
      .andExpect(jsonPath("$.language_code").value("fin"))
      .andExpect(jsonPath("$.level_code").value("PERUS"))
      .andExpect(jsonPath("$.exam_date").value("2026-10-15"))
      .andExpect(jsonPath("$.subtests", hasSize(2)))
      .andExpect(jsonPath("$.subtests[0]").value("READING"))
      .andExpect(jsonPath("$.subtests[1]").value("SPEAKING"));
  }

  @Test
  public void testEvaluationOrderWithoutSubtestsSerialisesEmptyArray() throws Exception {
    final PublicEvaluationOrderDTO order = PublicEvaluationOrderDTO
      .builder()
      .id(19L)
      .languageCode("fin")
      .levelCode("PERUS")
      .examDate(LocalDate.of(2026, 10, 15))
      .subtests(List.of())
      .build();

    when(publicEvaluationService.getEvaluationOrder(19L)).thenReturn(order);

    mockMvc
      .perform(get(BASE_URL + "/order/19"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.subtests").isArray())
      .andExpect(jsonPath("$.subtests").isEmpty());
  }

  @Test
  public void testEvaluationOrderDoesNotExposePersonalDetails() throws Exception {
    final PublicEvaluationOrderDTO order = PublicEvaluationOrderDTO
      .builder()
      .id(19L)
      .languageCode("fin")
      .levelCode("PERUS")
      .examDate(LocalDate.of(2026, 10, 15))
      .subtests(List.of(Subtest.READING, Subtest.SPEAKING))
      .build();

    when(publicEvaluationService.getEvaluationOrder(19L)).thenReturn(order);

    mockMvc
      .perform(get(BASE_URL + "/order/19"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.*", hasSize(5)))
      .andExpect(jsonPath("$.first_names").doesNotExist())
      .andExpect(jsonPath("$.last_name").doesNotExist())
      .andExpect(jsonPath("$.email").doesNotExist())
      .andExpect(jsonPath("$.birthdate").doesNotExist());
  }

  @Test
  public void testUnknownEvaluationOrderReturnsNotFound() throws Exception {
    when(publicEvaluationService.getEvaluationOrder(404L))
      .thenThrow(new NotFoundException("Evaluation order not found"));

    mockMvc.perform(get(BASE_URL + "/order/404")).andExpect(status().isNotFound());
  }

  @Test
  public void testNonNumericEvaluationOrderIdIsNotRouted() throws Exception {
    mockMvc.perform(get(BASE_URL + "/order/abc")).andExpect(status().isNotFound());
  }

  @Test
  public void testEvaluationOrderWithoutIdIsNotRouted() throws Exception {
    mockMvc.perform(get(BASE_URL + "/order")).andExpect(status().isNotFound());
  }

  private static final String ORDER_JSON =
    """
    {
      "first_names": "Matti Juhani",
      "last_name": "Meikäläinen",
      "email": "matti@example.com",
      "birthdate": "1990-01-01",
      "subtests": ["READING", "WRITING"]
    }
    """;

  @Test
  public void testCreateEvaluationOrderReturnsPaymentRedirect() throws Exception {
    when(publicEvaluationService.createEvaluationOrder(eq(19L), any(), eq(AppLocale.SV)))
      .thenReturn(
        PublicEvaluationOrderCreatedDTO
          .builder()
          .evaluationOrderId(7L)
          .redirect("https://pay.paytrail.com/pay/7")
          .build()
      );

    mockMvc
      .perform(
        post(BASE_URL + "/19/order")
          .param("lang", "sv")
          .with(csrf())
          .contentType(MediaType.APPLICATION_JSON)
          .content(ORDER_JSON)
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.evaluation_order_id").value(7))
      .andExpect(jsonPath("$.redirect").value("https://pay.paytrail.com/pay/7"));

    verify(publicEvaluationService)
      .createEvaluationOrder(
        eq(19L),
        argThat(dto ->
          "Matti Juhani".equals(dto.firstNames()) &&
          "Meikäläinen".equals(dto.lastName()) &&
          "matti@example.com".equals(dto.email()) &&
          "1990-01-01".equals(dto.birthdate()) &&
          List.of(Subtest.READING, Subtest.WRITING).equals(dto.subtests())
        ),
        eq(AppLocale.SV)
      );
  }

  @Test
  public void testCreateEvaluationOrderWithoutSubtestsIsBadRequest() throws Exception {
    mockMvc
      .perform(
        post(BASE_URL + "/19/order")
          .with(csrf())
          .contentType(MediaType.APPLICATION_JSON)
          .content(ORDER_JSON.replace("[\"READING\", \"WRITING\"]", "[]"))
      )
      .andExpect(status().isBadRequest());

    verifyNoInteractions(publicEvaluationService);
  }

  @Test
  public void testCreateEvaluationOrderForClosedPeriodIsBadRequest() throws Exception {
    when(publicEvaluationService.createEvaluationOrder(eq(19L), any(), any()))
      .thenThrow(new APIException(APIExceptionType.EVALUATION_PERIOD_NOT_OPEN));

    mockMvc
      .perform(post(BASE_URL + "/19/order").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(ORDER_JSON))
      .andExpect(status().isBadRequest())
      .andExpect(jsonPath("$.errorCode").value("evaluationPeriodNotOpen"));
  }

  @Test
  public void testPaymentSuccessRedirectsToStatusPage() throws Exception {
    when(publicEvaluationService.completeEvaluationPayment(any(), eq(AppLocale.SV))).thenReturn(7L);
    when(publicEvaluationService.getEvaluationPaymentSuccessRedirectUrl(AppLocale.SV, 7L)).thenReturn(SUCCESS_URL);

    mockMvc
      .perform(get(BASE_URL + "/payment/success").param("lang", "sv").param("checkout-transaction-id", "t-1"))
      .andExpect(status().is3xxRedirection())
      .andExpect(redirectedUrl(SUCCESS_URL));

    verify(publicEvaluationService)
      .completeEvaluationPayment(
        argThat(params -> "t-1".equals(params.get("checkout-transaction-id"))),
        eq(AppLocale.SV)
      );
  }

  @Test
  public void testPaymentSuccessCallbackReturnsOk() throws Exception {
    when(publicEvaluationService.completeEvaluationPayment(any(), any())).thenReturn(7L);

    mockMvc
      .perform(get(BASE_URL + "/payment/success").param("lang", "fi").param("callback", "true"))
      .andExpect(status().isOk())
      .andExpect(redirectedUrl(null));
  }

  @Test
  public void testFailedPaymentSuccessRedirectsToErrorPage() throws Exception {
    when(publicEvaluationService.completeEvaluationPayment(any(), any()))
      .thenThrow(new APIException(APIExceptionType.PAYMENT_AMOUNT_MISMATCH));
    when(publicEvaluationService.getEvaluationPaymentErrorRedirectUrl(AppLocale.FI)).thenReturn(ERROR_URL);

    mockMvc
      .perform(get(BASE_URL + "/payment/success").param("lang", "fi"))
      .andExpect(status().is3xxRedirection())
      .andExpect(redirectedUrl(ERROR_URL));
  }

  @Test
  public void testFailedPaymentSuccessCallbackIsBadRequest() throws Exception {
    when(publicEvaluationService.completeEvaluationPayment(any(), any())).thenThrow(new RuntimeException("db"));

    mockMvc
      .perform(get(BASE_URL + "/payment/success").param("lang", "fi").param("callback", "true"))
      .andExpect(status().isBadRequest());
  }

  @Test
  public void testPaymentCancelRedirectsToCancelPage() throws Exception {
    when(publicEvaluationService.getCancelledEvaluationOrderId(any())).thenReturn(Optional.of(7L));
    when(publicEvaluationService.getEvaluationPaymentCancelRedirectUrl(AppLocale.EN, 7L)).thenReturn(CANCEL_URL);

    mockMvc
      .perform(get(BASE_URL + "/payment/cancel").param("lang", "en"))
      .andExpect(status().is3xxRedirection())
      .andExpect(redirectedUrl(CANCEL_URL));
  }

  @Test
  public void testPaymentCancelForUnknownPaymentRedirectsToErrorPage() throws Exception {
    when(publicEvaluationService.getCancelledEvaluationOrderId(any())).thenReturn(Optional.empty());
    when(publicEvaluationService.getEvaluationPaymentErrorRedirectUrl(AppLocale.FI)).thenReturn(ERROR_URL);

    mockMvc
      .perform(get(BASE_URL + "/payment/cancel"))
      .andExpect(status().is3xxRedirection())
      .andExpect(redirectedUrl(ERROR_URL));
  }

  @Test
  public void testPaymentCancelCallbackReturnsOk() throws Exception {
    when(publicEvaluationService.getCancelledEvaluationOrderId(any())).thenReturn(Optional.of(7L));

    mockMvc
      .perform(get(BASE_URL + "/payment/cancel").param("callback", "true"))
      .andExpect(status().isOk())
      .andExpect(redirectedUrl(null));
  }
}
