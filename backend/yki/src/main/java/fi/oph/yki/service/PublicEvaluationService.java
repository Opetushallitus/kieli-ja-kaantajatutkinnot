package fi.oph.yki.service;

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
import fi.oph.yki.model.ExamDateLanguage;
import fi.oph.yki.model.type.AppLocale;
import fi.oph.yki.model.type.PaymentState;
import fi.oph.yki.model.type.PaymentStatus;
import fi.oph.yki.model.type.Subtest;
import fi.oph.yki.payment.PaymentProvider;
import fi.oph.yki.payment.paytrail.Customer;
import fi.oph.yki.payment.paytrail.Item;
import fi.oph.yki.payment.paytrail.PaytrailConfig;
import fi.oph.yki.payment.paytrail.PaytrailResponseDTO;
import fi.oph.yki.repository.EvaluationOrderRepository;
import fi.oph.yki.repository.EvaluationOrderSubtestRepository;
import fi.oph.yki.repository.EvaluationPaymentRepository;
import fi.oph.yki.repository.EvaluationRepository;
import fi.oph.yki.util.LocalisationUtil;
import fi.oph.yki.util.RegistrationSubtestUtil;
import fi.oph.yki.util.exception.APIException;
import fi.oph.yki.util.exception.APIExceptionType;
import fi.oph.yki.util.exception.NotFoundException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@RequiredArgsConstructor
@Service
public class PublicEvaluationService {

  private static final Logger LOG = LoggerFactory.getLogger(PublicEvaluationService.class);
  public static final String ORDER_NUMBER_PREFIX = "YKI-EVAL";

  private final EvaluationRepository evaluationRepository;

  private final EvaluationOrderRepository evaluationOrderRepository;

  private final EvaluationOrderSubtestRepository evaluationOrderSubtestRepository;

  private final EvaluationPaymentRepository evaluationPaymentRepository;

  private final EvaluationFeeService evaluationFeeService;

  private final EvaluationEmailService evaluationEmailService;

  private final PaymentProvider paymentProvider;

  private final AuditService auditService;

  private final Environment environment;

  private static PublicEvaluationPeriodDTO toDTO(final Evaluation evaluation, final LocalDate today) {
    final var start = evaluation.getEvaluationStartDate();
    final var end = evaluation.getEvaluationEndDate();
    return PublicEvaluationPeriodDTO
      .builder()
      .id(evaluation.getId())
      .examDate(evaluation.getExamDateLanguage().getExamDate().getExamDate())
      .languageCode(evaluation.getExamDateLanguage().getLanguageCode())
      .levelCode(evaluation.getExamDateLanguage().getLevelCode())
      .evaluationStartDate(start)
      .evaluationEndDate(end)
      .open(isOpen(evaluation, today))
      .build();
  }

  private static boolean isOpen(final Evaluation evaluation, final LocalDate today) {
    return !evaluation.getEvaluationStartDate().isAfter(today) && !evaluation.getEvaluationEndDate().isBefore(today);
  }

  @Transactional(readOnly = true)
  public List<PublicEvaluationPeriodDTO> getUpcomingEvaluationPeriods() {
    final var today = LocalDate.now();
    return evaluationRepository
      .findByDeletedAtIsNullAndEvaluationEndDateGreaterThanEqual(today)
      .stream()
      .map(e -> toDTO(e, today))
      .toList();
  }

  @Transactional(readOnly = true)
  public PublicEvaluationPeriodDTO getEvaluationPeriod(final long id) {
    final var today = LocalDate.now();
    return evaluationRepository
      .findByIdAndDeletedAtIsNull(id)
      .map(e -> toDTO(e, today))
      .orElseThrow(() -> new NotFoundException(String.format("Evaluation not found with id: %d", id)));
  }

  private static PublicEvaluationOrderDTO toDTO(final EvaluationOrder evaluationOrder) {
    final var examDateLanguage = evaluationOrder.getEvaluation().getExamDateLanguage();
    return PublicEvaluationOrderDTO
      .builder()
      .id(evaluationOrder.getId())
      .languageCode(examDateLanguage.getLanguageCode())
      .levelCode(examDateLanguage.getLevelCode())
      .examDate(examDateLanguage.getExamDate().getExamDate())
      .subtests(evaluationOrder.getSubtests().stream().map(EvaluationOrderSubtest::getSubtest).toList())
      .build();
  }

  @Transactional(readOnly = true)
  public PublicEvaluationOrderDTO getEvaluationOrder(final long id) {
    return evaluationOrderRepository
      .findByIdAndDeletedAtIsNull(id)
      .map(PublicEvaluationService::toDTO)
      .orElseThrow(() -> new NotFoundException(String.format("Evaluation order not found with id: %d", id)));
  }

  /**
   * Saves the order and creates its Paytrail payment, as legacy {@code POST /evaluation/:id/order}.
   * Unlike legacy, both are in one transaction, so a failed Paytrail call leaves no order without a
   * payment.
   */
  @Transactional
  public PublicEvaluationOrderCreatedDTO createEvaluationOrder(
    final long evaluationId,
    final PublicEvaluationOrderCreateDTO orderDTO,
    final AppLocale appLocale
  ) {
    final Evaluation evaluation = evaluationRepository
      .findByIdAndDeletedAtIsNull(evaluationId)
      .orElseThrow(() -> new NotFoundException(String.format("Evaluation not found with id: %d", evaluationId)));

    if (!isOpen(evaluation, LocalDate.now())) {
      throw new APIException(APIExceptionType.EVALUATION_PERIOD_NOT_OPEN);
    }
    if (new HashSet<>(orderDTO.subtests()).size() != orderDTO.subtests().size()) {
      throw new APIException(APIExceptionType.EVALUATION_ORDER_DUPLICATE_SUBTESTS);
    }

    final EvaluationOrder evaluationOrder = saveEvaluationOrder(evaluation, orderDTO);
    final EvaluationPayment evaluationPayment = createEvaluationPayment(evaluationOrder, appLocale);
    auditService.logPublicById(YkiOperation.CREATE_EVALUATION_ORDER, String.valueOf(evaluationOrder.getId()));

    return PublicEvaluationOrderCreatedDTO
      .builder()
      .evaluationOrderId(evaluationOrder.getId())
      .redirect(evaluationPayment.getHref())
      .build();
  }

  private EvaluationOrder saveEvaluationOrder(
    final Evaluation evaluation,
    final PublicEvaluationOrderCreateDTO orderDTO
  ) {
    final EvaluationOrder evaluationOrder = new EvaluationOrder();
    evaluationOrder.setEvaluation(evaluation);
    evaluationOrder.setFirstNames(orderDTO.firstNames());
    evaluationOrder.setLastName(orderDTO.lastName());
    evaluationOrder.setEmail(orderDTO.email());
    evaluationOrder.setBirthdate(orderDTO.birthdate());
    evaluationOrder.setCreatedAt(LocalDateTime.now());
    evaluationOrderRepository.saveAndFlush(evaluationOrder);

    for (final Subtest subtest : orderDTO.subtests()) {
      final EvaluationOrderSubtest orderSubtest = new EvaluationOrderSubtest();
      orderSubtest.setEvaluationOrder(evaluationOrder);
      orderSubtest.setSubtest(subtest);
      evaluationOrder.getSubtests().add(evaluationOrderSubtestRepository.saveAndFlush(orderSubtest));
    }

    return evaluationOrder;
  }

  private EvaluationPayment createEvaluationPayment(final EvaluationOrder evaluationOrder, final AppLocale appLocale) {
    final List<Subtest> subtests = evaluationOrder
      .getSubtests()
      .stream()
      .map(EvaluationOrderSubtest::getSubtest)
      .toList();
    final BigDecimal amount = subtests
      .stream()
      .map(evaluationFeeService::evaluationFee)
      .reduce(BigDecimal.ZERO, BigDecimal::add);
    final List<Item> items = subtests
      .stream()
      .map(subtest ->
        Item
          .builder()
          .units(1)
          .unitPrice(toCents(evaluationFeeService.evaluationFee(subtest)))
          .vatPercentage(PaytrailConfig.VAT)
          .productCode(subtest.name())
          .description(itemDescription(evaluationOrder, subtest))
          .build()
      )
      .toList();
    final Customer customer = Customer
      .builder()
      .email(truncate(evaluationOrder.getEmail(), Customer.EMAIL_MAX_LENGTH))
      .firstName(truncate(evaluationOrder.getFirstNames(), Customer.FIRST_NAME_MAX_LENGTH))
      .lastName(truncate(evaluationOrder.getLastName(), Customer.LAST_NAME_MAX_LENGTH))
      .build();
    final String orderNumber = createOrderNumber();

    final PaytrailResponseDTO response = paymentProvider.createEvaluationPayment(
      items,
      orderNumber,
      customer,
      toCents(amount),
      appLocale
    );

    final EvaluationPayment evaluationPayment = new EvaluationPayment();
    evaluationPayment.setEvaluationOrder(evaluationOrder);
    evaluationPayment.setState(PaymentState.UNPAID);
    evaluationPayment.setAmount(amount);
    evaluationPayment.setReference(orderNumber);
    evaluationPayment.setTransactionId(response.getTransactionId());
    evaluationPayment.setHref(response.getHref());
    evaluationPayment.setCreatedAt(LocalDateTime.now());
    evaluationPayment.setModifiedAt(LocalDateTime.now());

    return evaluationPaymentRepository.saveAndFlush(evaluationPayment);
  }

  /**
   * As in legacy: the prefix, the Unix time in seconds without its first four digits, and the
   * shared payment order number sequence.
   */
  private String createOrderNumber() {
    final String unixTime = String.valueOf(System.currentTimeMillis() / 1000).substring(4);

    return String.format(
      "%s%s%09d",
      ORDER_NUMBER_PREFIX,
      unixTime,
      evaluationPaymentRepository.getNextOrderNumberSuffix()
    );
  }

  /**
   * The same Finnish lines as legacy, which Paytrail shows to the customer and on the reports.
   */
  private static String itemDescription(final EvaluationOrder evaluationOrder, final Subtest subtest) {
    final Locale locale = LocalisationUtil.LOCALE_FI;
    final ExamDateLanguage examDateLanguage = evaluationOrder.getEvaluation().getExamDateLanguage();

    return String.join(
      "",
      "Yleinen kielitutkinto (YKI): Tarkistusarviointi\n",
      String.join(
        ", ",
        LocalisationUtil.translate(locale, "common.language." + examDateLanguage.getLanguageCode()),
        LocalisationUtil.translate(locale, RegistrationEmailService.levelKey(examDateLanguage.getLevelCode())),
        LocalisationUtil.translate(locale, RegistrationSubtestUtil.subtestKey(subtest))
      ),
      "\n",
      "Tutkintopäivä: " + examDateLanguage.getExamDate().getExamDate() + "\n",
      evaluationOrder.getLastName() + ", " + evaluationOrder.getFirstNames() + "\n"
    );
  }

  /**
   * Marks the payment paid and sends the confirmation emails, as the legacy Paytrail success
   * handler. Paytrail calls the success URL more than once, so the emails go only on the first call.
   *
   * @return the id of the paid evaluation order
   */
  @Transactional
  public long completeEvaluationPayment(final Map<String, String> paymentParams, final AppLocale appLocale) {
    final String transactionId = paymentParams.get("checkout-transaction-id");

    if (!paymentProvider.validate(paymentParams)) {
      LOG.error("Evaluation payment validation failed for transaction {}", transactionId);
      throw new APIException(APIExceptionType.PAYMENT_VALIDATION_FAIL);
    }

    final EvaluationPayment evaluationPayment = evaluationPaymentRepository
      .findWithLockingByTransactionId(transactionId)
      .orElseThrow(() -> new APIException(APIExceptionType.NOT_FOUND));

    if (PaymentStatus.fromString(paymentParams.get("checkout-status")) != PaymentStatus.OK) {
      LOG.error(
        "Evaluation payment success called for transaction {} with status {}",
        transactionId,
        paymentParams.get("checkout-status")
      );
      throw new APIException(APIExceptionType.PAYMENT_VALIDATION_FAIL);
    }

    final int amount = Integer.parseInt(paymentParams.get("checkout-amount"));
    if (amount != toCents(evaluationPayment.getAmount())) {
      LOG.error(
        "Evaluation payment {} amount ({}) does not match expected amount ({})",
        evaluationPayment.getId(),
        amount,
        toCents(evaluationPayment.getAmount())
      );
      throw new APIException(APIExceptionType.PAYMENT_AMOUNT_MISMATCH);
    }

    if (!evaluationPayment.getReference().equals(paymentParams.get("checkout-reference"))) {
      LOG.error(
        "Checkout reference ({}) does not match evaluation payment reference ({})",
        paymentParams.get("checkout-reference"),
        evaluationPayment.getReference()
      );
      throw new APIException(APIExceptionType.PAYMENT_REFERENCE_MISMATCH);
    }

    final EvaluationOrder evaluationOrder = evaluationPayment.getEvaluationOrder();

    if (evaluationPayment.getState() != PaymentState.PAID) {
      evaluationPayment.setState(PaymentState.PAID);
      evaluationPayment.setPaidAt(LocalDateTime.now());
      evaluationPayment.setModifiedAt(LocalDateTime.now());
      evaluationPaymentRepository.saveAndFlush(evaluationPayment);
      auditService.logPublicById(YkiOperation.COMPLETE_EVALUATION_PAYMENT, evaluationPayment.getReference());

      evaluationEmailService.sendEvaluationPaymentSuccessEmails(
        evaluationOrder,
        evaluationPayment,
        Locale.forLanguageTag(appLocale.name().toLowerCase())
      );
    }

    return evaluationOrder.getId();
  }

  /**
   * As the legacy Paytrail error handler, the payment is left unpaid, so the user can order again.
   */
  @Transactional(readOnly = true)
  public Optional<Long> getCancelledEvaluationOrderId(final Map<String, String> paymentParams) {
    if (!paymentProvider.validate(paymentParams)) {
      LOG.error(
        "Evaluation payment validation failed for cancelled transaction {}",
        paymentParams.get("checkout-transaction-id")
      );
      return Optional.empty();
    }

    return evaluationPaymentRepository
      .findByTransactionId(paymentParams.get("checkout-transaction-id"))
      .map(evaluationPayment -> evaluationPayment.getEvaluationOrder().getId());
  }

  public String getEvaluationPaymentSuccessRedirectUrl(final AppLocale appLocale, final long evaluationOrderId) {
    return getEvaluationPaymentStatusRedirectUrl("payment-success", appLocale, evaluationOrderId);
  }

  public String getEvaluationPaymentCancelRedirectUrl(final AppLocale appLocale, final long evaluationOrderId) {
    return getEvaluationPaymentStatusRedirectUrl("payment-cancel", appLocale, evaluationOrderId);
  }

  public String getEvaluationPaymentErrorRedirectUrl(final AppLocale appLocale) {
    return getEvaluationPaymentStatusRedirectUrl("payment-error", appLocale, null);
  }

  private String getEvaluationPaymentStatusRedirectUrl(
    final String status,
    final AppLocale appLocale,
    final Long evaluationOrderId
  ) {
    final String statusUrl = String.format(
      "%s/tarkistusarviointi/maksu/tila?status=%s&lang=%s",
      environment.getRequiredProperty("app.base-url.public-frontend"),
      status,
      appLocale.name().toLowerCase()
    );

    return evaluationOrderId != null ? statusUrl + "&id=" + evaluationOrderId : statusUrl;
  }

  private static int toCents(final BigDecimal euros) {
    return euros.movePointRight(2).intValueExact();
  }

  private static String truncate(final String value, final int maxLength) {
    return value.substring(0, Math.min(value.length(), maxLength));
  }
}
