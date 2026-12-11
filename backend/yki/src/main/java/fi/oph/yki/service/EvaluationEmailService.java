package fi.oph.yki.service;

import fi.oph.yki.model.EmailType;
import fi.oph.yki.model.EvaluationOrder;
import fi.oph.yki.model.EvaluationOrderSubtest;
import fi.oph.yki.model.EvaluationPayment;
import fi.oph.yki.model.ExamDateLanguage;
import fi.oph.yki.model.type.Subtest;
import fi.oph.yki.service.email.EmailAttachmentData;
import fi.oph.yki.service.email.EmailData;
import fi.oph.yki.service.email.EmailService;
import fi.oph.yki.service.receipt.ReceiptRenderer;
import fi.oph.yki.util.EmailFormatUtil;
import fi.oph.yki.util.LocalisationUtil;
import fi.oph.yki.util.RegistrationSubtestUtil;
import fi.oph.yki.util.TemplateRenderer;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class EvaluationEmailService {

  private static final Logger LOG = LoggerFactory.getLogger(EvaluationEmailService.class);

  private final TemplateRenderer templateRenderer;
  private final EmailService emailService;
  private final EvaluationFeeService evaluationFeeService;
  private final ReceiptRenderer receiptRenderer;
  private final Environment environment;

  /**
   * As in legacy, the customer gets a confirmation with the receipt in the payment language, and
   * Kirjaamo gets the order details in Finnish.
   */
  public void sendEvaluationPaymentSuccessEmails(
    final EvaluationOrder evaluationOrder,
    final EvaluationPayment evaluationPayment,
    final Locale locale
  ) {
    sendCustomerEmail(evaluationOrder, evaluationPayment, locale);
    sendKirjaamoEmail(evaluationOrder, evaluationPayment);
  }

  private void sendCustomerEmail(
    final EvaluationOrder evaluationOrder,
    final EvaluationPayment evaluationPayment,
    final Locale locale
  ) {
    final Map<String, Object> params = orderParams(evaluationOrder, evaluationPayment, locale);
    params.put("subtests", subtestNames(evaluationOrder, locale));

    saveEmail(
      evaluationOrder.getFirstNames() + " " + evaluationOrder.getLastName(),
      evaluationOrder.getEmail(),
      EmailType.EVALUATION_PAYMENT_SUCCESS,
      "evaluation-payment-success",
      LocalisationUtil.translate(locale, "email.evaluation_payment_success.subject") + ":",
      params,
      locale,
      receipt(evaluationOrder, evaluationPayment, locale)
    );
  }

  private void sendKirjaamoEmail(final EvaluationOrder evaluationOrder, final EvaluationPayment evaluationPayment) {
    final Locale locale = LocalisationUtil.LOCALE_FI;
    final Map<String, Object> params = orderParams(evaluationOrder, evaluationPayment, locale);
    params.put("subtests", subtestNames(evaluationOrder, locale));
    params.put("first_names", evaluationOrder.getFirstNames());
    params.put("last_name", evaluationOrder.getLastName());
    params.put("birthdate", evaluationOrder.getBirthdate());
    params.put("email", evaluationOrder.getEmail());
    params.put("order_number", evaluationPayment.getReference());

    saveEmail(
      "Kirjaamo",
      environment.getRequiredProperty("app.evaluation.kirjaamo-email"),
      EmailType.EVALUATION_PAYMENT_KIRJAAMO,
      "evaluation-payment-kirjaamo",
      "YKI,",
      params,
      locale,
      List.of()
    );
  }

  private List<EmailAttachmentData> receipt(
    final EvaluationOrder evaluationOrder,
    final EvaluationPayment evaluationPayment,
    final Locale locale
  ) {
    final Map<String, Object> params = orderParams(evaluationOrder, evaluationPayment, locale);
    final String paidAt = EmailFormatUtil.formatDateWithDots(evaluationPayment.getPaidAt().toLocalDate());
    params.put("receipt_id", evaluationPayment.getReference());
    params.put("receipt_date", paidAt);
    params.put("payment_date", paidAt);
    params.put("first_name", evaluationOrder.getFirstNames());
    params.put("last_name", evaluationOrder.getLastName());
    params.put("subtests", receiptSubtests(evaluationOrder, locale));

    try {
      final byte[] receipt = receiptRenderer.renderPdf("receipt-evaluation-payment", params, locale);

      return List.of(
        EmailAttachmentData
          .builder()
          .name(evaluationPayment.getReference() + ".pdf")
          .contentType("application/pdf")
          .data(receipt)
          .build()
      );
    } catch (final Exception e) {
      LOG.error(
        "Rendering receipt for evaluation payment {} failed, sending email without it",
        evaluationPayment.getId(),
        e
      );
      return List.of();
    }
  }

  private Map<String, Object> orderParams(
    final EvaluationOrder evaluationOrder,
    final EvaluationPayment evaluationPayment,
    final Locale locale
  ) {
    final ExamDateLanguage examDateLanguage = evaluationOrder.getEvaluation().getExamDateLanguage();

    final Map<String, Object> params = new HashMap<>();
    params.put("language", LocalisationUtil.translate(locale, "common.language." + examDateLanguage.getLanguageCode()));
    params.put(
      "level",
      LocalisationUtil.translate(locale, RegistrationEmailService.levelKey(examDateLanguage.getLevelCode()))
    );
    params.put("exam_date", EmailFormatUtil.formatDateWithDots(examDateLanguage.getExamDate().getExamDate()));
    params.put("order_time", EmailFormatUtil.formatDateWithDots(evaluationOrder.getCreatedAt().toLocalDate()));
    params.put("amount", EmailFormatUtil.formatPrice(evaluationPayment.getAmount().doubleValue()));

    return params;
  }

  private static List<String> subtestNames(final EvaluationOrder evaluationOrder, final Locale locale) {
    return subtests(evaluationOrder)
      .stream()
      .map(subtest -> LocalisationUtil.translate(locale, RegistrationSubtestUtil.subtestKey(subtest)))
      .toList();
  }

  private List<Map<String, Object>> receiptSubtests(final EvaluationOrder evaluationOrder, final Locale locale) {
    return subtests(evaluationOrder)
      .stream()
      .map(subtest ->
        Map.<String, Object>of(
          "name",
          LocalisationUtil.translate(locale, RegistrationSubtestUtil.subtestKey(subtest)),
          "price",
          Map.of(
            "emailTemplate",
            EmailFormatUtil.formatPrice(evaluationFeeService.evaluationFee(subtest).doubleValue())
          )
        )
      )
      .toList();
  }

  private static List<Subtest> subtests(final EvaluationOrder evaluationOrder) {
    return evaluationOrder.getSubtests().stream().map(EvaluationOrderSubtest::getSubtest).toList();
  }

  private void saveEmail(
    final String recipientName,
    final String recipientAddress,
    final EmailType emailType,
    final String templateName,
    final String subjectStub,
    final Map<String, Object> params,
    final Locale locale,
    final List<EmailAttachmentData> attachments
  ) {
    final String subject = String.format(
      "%s %s %s, %s",
      subjectStub,
      params.get("language"),
      ((String) params.get("level")).toLowerCase(locale),
      params.get("exam_date")
    );

    emailService.saveEmail(
      emailType,
      EmailData
        .builder()
        .recipientName(recipientName)
        .recipientAddress(recipientAddress)
        .subject(subject)
        .body(templateRenderer.render(templateName, params, locale))
        .attachments(attachments)
        .build()
    );
  }
}
