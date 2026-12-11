package fi.oph.yki.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import fi.oph.yki.Factory;
import fi.oph.yki.PostgresTestcontainerConfig;
import fi.oph.yki.api.dto.PublicEvaluationOrderCreateDTO;
import fi.oph.yki.api.dto.PublicEvaluationOrderCreatedDTO;
import fi.oph.yki.api.dto.PublicEvaluationOrderDTO;
import fi.oph.yki.api.dto.PublicEvaluationPeriodDTO;
import fi.oph.yki.audit.AuditService;
import fi.oph.yki.audit.YkiOperation;
import fi.oph.yki.model.Evaluation;
import fi.oph.yki.model.EvaluationOrder;
import fi.oph.yki.model.EvaluationOrderSubtest;
import fi.oph.yki.model.EvaluationPayment;
import fi.oph.yki.model.ExamDate;
import fi.oph.yki.model.ExamDateLanguage;
import fi.oph.yki.model.type.AppLocale;
import fi.oph.yki.model.type.PaymentState;
import fi.oph.yki.model.type.Subtest;
import fi.oph.yki.payment.PaymentProvider;
import fi.oph.yki.payment.paytrail.Customer;
import fi.oph.yki.payment.paytrail.Item;
import fi.oph.yki.payment.paytrail.PaytrailResponseDTO;
import fi.oph.yki.repository.EvaluationOrderRepository;
import fi.oph.yki.repository.EvaluationOrderSubtestRepository;
import fi.oph.yki.repository.EvaluationPaymentRepository;
import fi.oph.yki.repository.EvaluationRepository;
import fi.oph.yki.util.LocalisationUtil;
import fi.oph.yki.util.exception.APIException;
import fi.oph.yki.util.exception.APIExceptionType;
import fi.oph.yki.util.exception.NotFoundException;
import jakarta.annotation.Resource;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;

@DataJpaTest
@ActiveProfiles("test-postgres")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestcontainerConfig.class)
public class PublicEvaluationServiceTest {

  @Resource
  private EvaluationRepository evaluationRepository;

  @Resource
  private EvaluationOrderRepository evaluationOrderRepository;

  @Resource
  private EvaluationOrderSubtestRepository evaluationOrderSubtestRepository;

  @Resource
  private EvaluationPaymentRepository evaluationPaymentRepository;

  @Resource
  private Environment environment;

  @Resource
  private TestEntityManager entityManager;

  private PublicEvaluationService publicEvaluationService;

  private PaymentProvider paymentProvider;

  private EvaluationEmailService evaluationEmailService;

  private AuditService auditService;

  private ExamDate examDate;

  @BeforeEach
  public void setup() {
    paymentProvider = mock(PaymentProvider.class);
    evaluationEmailService = mock(EvaluationEmailService.class);
    auditService = mock(AuditService.class);
    publicEvaluationService =
      new PublicEvaluationService(
        evaluationRepository,
        evaluationOrderRepository,
        evaluationOrderSubtestRepository,
        evaluationPaymentRepository,
        new EvaluationFeeService(environment),
        evaluationEmailService,
        paymentProvider,
        auditService,
        environment
      );

    examDate = Factory.examDate();
    entityManager.persist(examDate);
  }

  private static PublicEvaluationOrderCreateDTO orderDTO(final Subtest... subtests) {
    return PublicEvaluationOrderCreateDTO
      .builder()
      .firstNames("Matti Juhani")
      .lastName("Meikäläinen")
      .email("matti@example.com")
      .birthdate("1990-01-01")
      .subtests(List.of(subtests))
      .build();
  }

  private void mockPaytrail() {
    final PaytrailResponseDTO response = PaytrailResponseDTO
      .builder()
      .transactionId("transaction-1")
      .href("https://pay.paytrail.com/pay/1")
      .build();
    when(paymentProvider.createEvaluationPayment(anyList(), anyString(), any(), anyInt(), any())).thenReturn(response);
  }

  private EvaluationPayment persistPayment(final Subtest... subtests) {
    final EvaluationOrder evaluationOrder = Factory.evaluationOrder(createEvaluation("fin"));
    entityManager.persist(evaluationOrder.getEvaluation());
    entityManager.persist(evaluationOrder);
    for (final Subtest subtest : subtests) {
      entityManager.persist(Factory.evaluationOrderSubtest(evaluationOrder, subtest));
    }
    final EvaluationPayment evaluationPayment = Factory.evaluationPayment(evaluationOrder);
    entityManager.persist(evaluationPayment);
    entityManager.flush();
    entityManager.clear();

    return evaluationPayment;
  }

  private static Map<String, String> paytrailParams(
    final EvaluationPayment evaluationPayment,
    final String status,
    final String amount
  ) {
    return Map.of(
      "checkout-transaction-id",
      evaluationPayment.getTransactionId(),
      "checkout-reference",
      evaluationPayment.getReference(),
      "checkout-status",
      status,
      "checkout-amount",
      amount
    );
  }

  private Evaluation createEvaluation(final String languageCode) {
    final ExamDateLanguage examDateLanguage = Factory.examDateLanguage(examDate);
    examDateLanguage.setLanguageCode(languageCode);
    entityManager.persist(examDateLanguage);

    return Factory.evaluation(examDate, examDateLanguage);
  }

  private long persistAndDetach(final Evaluation evaluation) {
    entityManager.persist(evaluation);
    entityManager.flush();
    entityManager.clear();

    return evaluation.getId();
  }

  private long persistAndDetach(final EvaluationOrder evaluationOrder, final Subtest... subtests) {
    entityManager.persist(evaluationOrder.getEvaluation());
    entityManager.persist(evaluationOrder);
    for (final Subtest subtest : subtests) {
      entityManager.persist(Factory.evaluationOrderSubtest(evaluationOrder, subtest));
    }
    entityManager.flush();
    entityManager.clear();

    return evaluationOrder.getId();
  }

  @Test
  public void testOngoingPeriodIsReturnedAsOpen() {
    final Evaluation evaluation = createEvaluation("fin");
    persistAndDetach(evaluation);

    final List<PublicEvaluationPeriodDTO> result = publicEvaluationService.getUpcomingEvaluationPeriods();

    assertEquals(1, result.size());
    final PublicEvaluationPeriodDTO period = result.get(0);
    assertEquals(evaluation.getId(), period.id());
    assertEquals(LocalDate.of(2026, 6, 15), period.examDate());
    assertEquals("fin", period.languageCode());
    assertEquals("PERUS", period.levelCode());
    assertEquals(LocalDate.now().minusDays(10), period.evaluationStartDate());
    assertEquals(LocalDate.now().plusDays(10), period.evaluationEndDate());
    assertTrue(period.open());
  }

  @Test
  public void testPeriodStartingInFutureIsReturnedButNotOpen() {
    final Evaluation evaluation = createEvaluation("swe");
    evaluation.setEvaluationStartDate(LocalDate.now().plusDays(5));

    persistAndDetach(evaluation);
    final List<PublicEvaluationPeriodDTO> result = publicEvaluationService.getUpcomingEvaluationPeriods();

    assertEquals(1, result.size());
    assertFalse(result.get(0).open());
  }

  @Test
  public void testPeriodEndedBeforeTodayIsExcluded() {
    final Evaluation evaluation = createEvaluation("eng");
    evaluation.setEvaluationStartDate(LocalDate.now().minusDays(20));
    evaluation.setEvaluationEndDate(LocalDate.now().minusDays(1));

    persistAndDetach(evaluation);
    final List<PublicEvaluationPeriodDTO> result = publicEvaluationService.getUpcomingEvaluationPeriods();

    assertTrue(result.isEmpty());
  }

  @Test
  public void testPeriodEndingTodayIsReturnedAndOpen() {
    final Evaluation evaluation = createEvaluation("fin");
    evaluation.setEvaluationEndDate(LocalDate.now());

    persistAndDetach(evaluation);
    final List<PublicEvaluationPeriodDTO> result = publicEvaluationService.getUpcomingEvaluationPeriods();

    assertEquals(1, result.size());
    assertTrue(result.get(0).open());
  }

  @Test
  public void testPeriodStartingTodayIsOpen() {
    final Evaluation evaluation = createEvaluation("fin");
    evaluation.setEvaluationStartDate(LocalDate.now());

    persistAndDetach(evaluation);
    final List<PublicEvaluationPeriodDTO> result = publicEvaluationService.getUpcomingEvaluationPeriods();

    assertEquals(1, result.size());
    assertTrue(result.get(0).open());
  }

  @Test
  public void testDeletedPeriodIsExcluded() {
    final Evaluation evaluation = createEvaluation("fin");
    evaluation.setDeletedAt(LocalDateTime.now());

    persistAndDetach(evaluation);
    final List<PublicEvaluationPeriodDTO> result = publicEvaluationService.getUpcomingEvaluationPeriods();

    assertTrue(result.isEmpty());
  }

  @Test
  public void testReturnsEmptyListWhenNoEvaluationsExist() {
    assertTrue(publicEvaluationService.getUpcomingEvaluationPeriods().isEmpty());
  }

  @Test
  public void testOngoingPeriodIsReturnedByIdAsOpen() {
    final Evaluation evaluation = createEvaluation("fin");

    final long id = persistAndDetach(evaluation);
    final PublicEvaluationPeriodDTO period = publicEvaluationService.getEvaluationPeriod(id);

    assertEquals(id, period.id());
    assertEquals(LocalDate.of(2026, 6, 15), period.examDate());
    assertEquals("fin", period.languageCode());
    assertEquals("PERUS", period.levelCode());
    assertEquals(LocalDate.now().minusDays(10), period.evaluationStartDate());
    assertEquals(LocalDate.now().plusDays(10), period.evaluationEndDate());
    assertTrue(period.open());
  }

  @Test
  public void testPeriodEndedBeforeTodayIsStillReturnedByIdButNotOpen() {
    final Evaluation evaluation = createEvaluation("eng");
    evaluation.setEvaluationStartDate(LocalDate.now().minusDays(20));
    evaluation.setEvaluationEndDate(LocalDate.now().minusDays(1));

    final long id = persistAndDetach(evaluation);
    final PublicEvaluationPeriodDTO period = publicEvaluationService.getEvaluationPeriod(id);

    assertEquals(id, period.id());
    assertFalse(period.open());
  }

  @Test
  public void testDeletedPeriodIsNotFoundById() {
    final Evaluation evaluation = createEvaluation("fin");
    evaluation.setDeletedAt(LocalDateTime.now());

    final long id = persistAndDetach(evaluation);

    assertThrows(NotFoundException.class, () -> publicEvaluationService.getEvaluationPeriod(id));
  }

  @Test
  public void testUnknownIdIsNotFound() {
    assertThrows(NotFoundException.class, () -> publicEvaluationService.getEvaluationPeriod(-1L));
  }

  @Test
  public void testExamDateComesFromExamDateLanguageNotEvaluation() {
    final ExamDate staleExamDate = Factory.examDate();
    staleExamDate.setExamDate(LocalDate.of(2026, 11, 30));
    entityManager.persist(staleExamDate);

    final ExamDateLanguage examDateLanguage = Factory.examDateLanguage(examDate);
    entityManager.persist(examDateLanguage);

    final long id = persistAndDetach(Factory.evaluation(staleExamDate, examDateLanguage));

    assertEquals(LocalDate.of(2026, 6, 15), publicEvaluationService.getEvaluationPeriod(id).examDate());

    final List<PublicEvaluationPeriodDTO> result = publicEvaluationService.getUpcomingEvaluationPeriods();
    assertEquals(1, result.size());
    assertEquals(LocalDate.of(2026, 6, 15), result.get(0).examDate());
  }

  @Test
  public void testOrderIsReturnedById() {
    final EvaluationOrder evaluationOrder = Factory.evaluationOrder(createEvaluation("swe"));

    final long id = persistAndDetach(evaluationOrder);
    final PublicEvaluationOrderDTO order = publicEvaluationService.getEvaluationOrder(id);

    assertEquals(id, order.id());
    assertEquals("swe", order.languageCode());
    assertEquals("PERUS", order.levelCode());
    assertEquals(LocalDate.of(2026, 6, 15), order.examDate());
  }

  @Test
  public void testDeletedOrderIsNotFoundById() {
    final EvaluationOrder evaluationOrder = Factory.evaluationOrder(createEvaluation("fin"));
    evaluationOrder.setDeletedAt(LocalDateTime.now());

    final long id = persistAndDetach(evaluationOrder);

    assertThrows(NotFoundException.class, () -> publicEvaluationService.getEvaluationOrder(id));
  }

  @Test
  public void testUnknownOrderIdIsNotFound() {
    assertThrows(NotFoundException.class, () -> publicEvaluationService.getEvaluationOrder(-1L));
  }

  @Test
  public void testOrderSubtestsAreReturnedInIdOrder() {
    final EvaluationOrder evaluationOrder = Factory.evaluationOrder(createEvaluation("fin"));
    final long id = persistAndDetach(evaluationOrder, Subtest.WRITING, Subtest.READING);

    assertEquals(List.of(Subtest.WRITING, Subtest.READING), publicEvaluationService.getEvaluationOrder(id).subtests());
  }

  @Test
  public void testOrderWithoutSubtestsReturnsEmptyList() {
    final long id = persistAndDetach(Factory.evaluationOrder(createEvaluation("fin")));

    final List<Subtest> subtests = publicEvaluationService.getEvaluationOrder(id).subtests();

    assertNotNull(subtests);
    assertTrue(subtests.isEmpty());
  }

  @Test
  public void testCreateOrderSavesOrderAndPayment() {
    mockPaytrail();
    final Evaluation evaluation = createEvaluation("fin");
    final long evaluationId = persistAndDetach(evaluation);

    final PublicEvaluationOrderCreatedDTO created = publicEvaluationService.createEvaluationOrder(
      evaluationId,
      orderDTO(Subtest.WRITING, Subtest.LISTENING),
      AppLocale.SV
    );
    entityManager.flush();
    entityManager.clear();

    assertEquals("https://pay.paytrail.com/pay/1", created.redirect());

    final EvaluationOrder order = evaluationOrderRepository.findById(created.evaluationOrderId()).orElseThrow();
    assertEquals(evaluationId, order.getEvaluation().getId());
    assertEquals("Matti Juhani", order.getFirstNames());
    assertEquals("Meikäläinen", order.getLastName());
    assertEquals("matti@example.com", order.getEmail());
    assertEquals("1990-01-01", order.getBirthdate());
    assertNotNull(order.getCreatedAt());
    assertEquals(
      List.of(Subtest.WRITING, Subtest.LISTENING),
      order.getSubtests().stream().map(EvaluationOrderSubtest::getSubtest).toList()
    );

    final EvaluationPayment payment = evaluationPaymentRepository.findByTransactionId("transaction-1").orElseThrow();
    assertEquals(created.evaluationOrderId(), payment.getEvaluationOrder().getId());
    assertEquals(PaymentState.UNPAID, payment.getState());
    // writing 60 + listening 55.50 in application-test-postgres.yaml
    assertEquals(0, new BigDecimal("115.50").compareTo(payment.getAmount()));
    assertTrue(payment.getReference().matches("YKI-EVAL\\d{6}\\d{9}"));
    assertEquals("https://pay.paytrail.com/pay/1", payment.getHref());
    assertNull(payment.getPaidAt());

    verify(auditService).logPublicById(YkiOperation.CREATE_EVALUATION_ORDER, String.valueOf(order.getId()));
  }

  @Test
  public void testCreateOrderSendsSubtestItemsToPaytrail() {
    mockPaytrail();
    final long evaluationId = persistAndDetach(createEvaluation("swe"));

    publicEvaluationService.createEvaluationOrder(
      evaluationId,
      orderDTO(Subtest.READING, Subtest.SPEAKING),
      AppLocale.EN
    );

    final ArgumentCaptor<List<Item>> items = ArgumentCaptor.captor();
    final ArgumentCaptor<String> reference = ArgumentCaptor.captor();
    final ArgumentCaptor<Customer> customer = ArgumentCaptor.captor();
    verify(paymentProvider)
      .createEvaluationPayment(items.capture(), reference.capture(), customer.capture(), eq(11500), eq(AppLocale.EN));

    assertEquals(2, items.getValue().size());
    final Item reading = items.getValue().get(0);
    assertEquals("READING", reading.productCode());
    assertEquals(5000, reading.unitPrice());
    assertEquals(1, reading.units());
    assertEquals(0, reading.vatPercentage());
    assertEquals(
      "Yleinen kielitutkinto (YKI): Tarkistusarviointi\n" +
      "Ruotsi, Perustaso, Tekstin ymmärtäminen\n" +
      "Tutkintopäivä: 2026-06-15\n" +
      "Meikäläinen, Matti Juhani\n",
      reading.description()
    );
    assertEquals("SPEAKING", items.getValue().get(1).productCode());
    assertEquals(6500, items.getValue().get(1).unitPrice());

    assertTrue(reference.getValue().startsWith(PublicEvaluationService.ORDER_NUMBER_PREFIX));
    assertEquals("matti@example.com", customer.getValue().email());
    assertEquals("Matti Juhani", customer.getValue().firstName());
    assertEquals("Meikäläinen", customer.getValue().lastName());
  }

  @Test
  public void testCreateOrderForClosedPeriodThrows() {
    final Evaluation evaluation = createEvaluation("fin");
    evaluation.setEvaluationStartDate(LocalDate.now().plusDays(1));
    final long evaluationId = persistAndDetach(evaluation);

    assertCreateOrderThrows(evaluationId, orderDTO(Subtest.READING), APIExceptionType.EVALUATION_PERIOD_NOT_OPEN);
  }

  @Test
  public void testCreateOrderWithDuplicateSubtestsThrows() {
    final long evaluationId = persistAndDetach(createEvaluation("fin"));

    assertCreateOrderThrows(
      evaluationId,
      orderDTO(Subtest.READING, Subtest.READING),
      APIExceptionType.EVALUATION_ORDER_DUPLICATE_SUBTESTS
    );
  }

  @Test
  public void testCreateOrderForDeletedEvaluationIsNotFound() {
    final Evaluation evaluation = createEvaluation("fin");
    evaluation.setDeletedAt(LocalDateTime.now());
    final long evaluationId = persistAndDetach(evaluation);

    assertThrows(
      NotFoundException.class,
      () -> publicEvaluationService.createEvaluationOrder(evaluationId, orderDTO(Subtest.READING), AppLocale.FI)
    );
    verifyNoInteractions(paymentProvider);
  }

  private void assertCreateOrderThrows(
    final long evaluationId,
    final PublicEvaluationOrderCreateDTO orderDTO,
    final APIExceptionType expected
  ) {
    final APIException exception = assertThrows(
      APIException.class,
      () -> publicEvaluationService.createEvaluationOrder(evaluationId, orderDTO, AppLocale.FI)
    );
    assertEquals(expected, exception.getExceptionType());
    verifyNoInteractions(paymentProvider);
    assertTrue(evaluationOrderRepository.findAll().isEmpty());
  }

  @Test
  public void testCompletePaymentMarksPaymentPaidAndSendsEmails() {
    final EvaluationPayment evaluationPayment = persistPayment(Subtest.READING, Subtest.WRITING);
    when(paymentProvider.validate(any())).thenReturn(true);

    final long orderId = publicEvaluationService.completeEvaluationPayment(
      paytrailParams(evaluationPayment, "ok", "11000"),
      AppLocale.SV
    );
    entityManager.flush();
    entityManager.clear();

    assertEquals(evaluationPayment.getEvaluationOrder().getId(), orderId);
    final EvaluationPayment paid = evaluationPaymentRepository.findById(evaluationPayment.getId()).orElseThrow();
    assertEquals(PaymentState.PAID, paid.getState());
    assertNotNull(paid.getPaidAt());
    verify(evaluationEmailService)
      .sendEvaluationPaymentSuccessEmails(
        argThat(order -> order.getId() == orderId),
        argThat(payment -> payment.getId() == evaluationPayment.getId()),
        eq(LocalisationUtil.LOCALE_SV)
      );
    verify(auditService).logPublicById(YkiOperation.COMPLETE_EVALUATION_PAYMENT, evaluationPayment.getReference());
  }

  @Test
  public void testCompletePaymentTwiceSendsEmailsOnce() {
    final EvaluationPayment evaluationPayment = persistPayment(Subtest.READING);
    when(paymentProvider.validate(any())).thenReturn(true);

    publicEvaluationService.completeEvaluationPayment(paytrailParams(evaluationPayment, "ok", "11000"), AppLocale.FI);
    entityManager.flush();
    entityManager.clear();
    publicEvaluationService.completeEvaluationPayment(paytrailParams(evaluationPayment, "ok", "11000"), AppLocale.FI);

    verify(evaluationEmailService, times(1)).sendEvaluationPaymentSuccessEmails(any(), any(), any());
  }

  @Test
  public void testCompletePaymentWithInvalidSignatureThrows() {
    final EvaluationPayment evaluationPayment = persistPayment(Subtest.READING);
    when(paymentProvider.validate(any())).thenReturn(false);

    assertCompletePaymentThrows(
      paytrailParams(evaluationPayment, "ok", "11000"),
      evaluationPayment,
      APIExceptionType.PAYMENT_VALIDATION_FAIL
    );
  }

  @Test
  public void testCompletePaymentWithFailedStatusThrows() {
    final EvaluationPayment evaluationPayment = persistPayment(Subtest.READING);
    when(paymentProvider.validate(any())).thenReturn(true);

    assertCompletePaymentThrows(
      paytrailParams(evaluationPayment, "fail", "11000"),
      evaluationPayment,
      APIExceptionType.PAYMENT_VALIDATION_FAIL
    );
  }

  @Test
  public void testCompletePaymentWithWrongAmountThrows() {
    final EvaluationPayment evaluationPayment = persistPayment(Subtest.READING);
    when(paymentProvider.validate(any())).thenReturn(true);

    assertCompletePaymentThrows(
      paytrailParams(evaluationPayment, "ok", "100"),
      evaluationPayment,
      APIExceptionType.PAYMENT_AMOUNT_MISMATCH
    );
  }

  @Test
  public void testCompletePaymentWithWrongReferenceThrows() {
    final EvaluationPayment evaluationPayment = persistPayment(Subtest.READING);
    when(paymentProvider.validate(any())).thenReturn(true);
    final Map<String, String> params = new HashMap<>(paytrailParams(evaluationPayment, "ok", "11000"));
    params.put("checkout-reference", "YKI-EVAL-other");

    assertCompletePaymentThrows(params, evaluationPayment, APIExceptionType.PAYMENT_REFERENCE_MISMATCH);
  }

  @Test
  public void testCompletePaymentWithUnknownTransactionThrows() {
    final EvaluationPayment evaluationPayment = persistPayment(Subtest.READING);
    when(paymentProvider.validate(any())).thenReturn(true);
    final Map<String, String> params = new HashMap<>(paytrailParams(evaluationPayment, "ok", "11000"));
    params.put("checkout-transaction-id", "unknown");

    assertCompletePaymentThrows(params, evaluationPayment, APIExceptionType.NOT_FOUND);
  }

  private void assertCompletePaymentThrows(
    final Map<String, String> params,
    final EvaluationPayment evaluationPayment,
    final APIExceptionType expected
  ) {
    final APIException exception = assertThrows(
      APIException.class,
      () -> publicEvaluationService.completeEvaluationPayment(params, AppLocale.FI)
    );
    assertEquals(expected, exception.getExceptionType());
    assertEquals(
      PaymentState.UNPAID,
      evaluationPaymentRepository.findById(evaluationPayment.getId()).orElseThrow().getState()
    );
    verifyNoInteractions(evaluationEmailService);
  }

  @Test
  public void testCancelledPaymentReturnsOrderId() {
    final EvaluationPayment evaluationPayment = persistPayment(Subtest.READING);
    when(paymentProvider.validate(any())).thenReturn(true);

    assertEquals(
      Optional.of(evaluationPayment.getEvaluationOrder().getId()),
      publicEvaluationService.getCancelledEvaluationOrderId(paytrailParams(evaluationPayment, "fail", "11000"))
    );
  }

  @Test
  public void testCancelledPaymentWithInvalidSignatureReturnsEmpty() {
    final EvaluationPayment evaluationPayment = persistPayment(Subtest.READING);
    when(paymentProvider.validate(any())).thenReturn(false);

    assertEquals(
      Optional.empty(),
      publicEvaluationService.getCancelledEvaluationOrderId(paytrailParams(evaluationPayment, "fail", "11000"))
    );
  }

  @Test
  public void testPaymentStatusRedirectUrls() {
    final String base =
      environment.getRequiredProperty("app.base-url.public-frontend") + "/tarkistusarviointi/maksu/tila";

    assertEquals(
      base + "?status=payment-success&lang=sv&id=7",
      publicEvaluationService.getEvaluationPaymentSuccessRedirectUrl(AppLocale.SV, 7L)
    );
    assertEquals(
      base + "?status=payment-cancel&lang=fi&id=7",
      publicEvaluationService.getEvaluationPaymentCancelRedirectUrl(AppLocale.FI, 7L)
    );
    assertEquals(
      base + "?status=payment-error&lang=en",
      publicEvaluationService.getEvaluationPaymentErrorRedirectUrl(AppLocale.EN)
    );
  }
}
