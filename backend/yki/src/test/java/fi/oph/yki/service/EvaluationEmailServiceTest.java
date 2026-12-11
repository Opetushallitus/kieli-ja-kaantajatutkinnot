package fi.oph.yki.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

import fi.oph.yki.Factory;
import fi.oph.yki.PostgresTestcontainerConfig;
import fi.oph.yki.model.Email;
import fi.oph.yki.model.EmailAttachment;
import fi.oph.yki.model.EmailType;
import fi.oph.yki.model.Evaluation;
import fi.oph.yki.model.EvaluationOrder;
import fi.oph.yki.model.EvaluationPayment;
import fi.oph.yki.model.ExamDate;
import fi.oph.yki.model.ExamDateLanguage;
import fi.oph.yki.model.type.Subtest;
import fi.oph.yki.repository.EmailRepository;
import fi.oph.yki.service.receipt.ReceiptRenderer;
import fi.oph.yki.util.LocalisationUtil;
import jakarta.annotation.Resource;
import jakarta.persistence.EntityManager;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;

@WithMockUser
@SpringBootTest
@ActiveProfiles("test-postgres")
@Import(PostgresTestcontainerConfig.class)
@Transactional
class EvaluationEmailServiceTest {

  @Resource
  private EvaluationEmailService evaluationEmailService;

  @Resource
  private EmailRepository emailRepository;

  @Resource
  private Environment environment;

  @Resource
  private EntityManager entityManager;

  @MockitoSpyBean
  private ReceiptRenderer receiptRenderer;

  private EvaluationPayment persistPaidPayment(final Subtest... subtests) {
    final ExamDate examDate = Factory.examDate();
    entityManager.persist(examDate);
    final ExamDateLanguage examDateLanguage = Factory.examDateLanguage(examDate);
    entityManager.persist(examDateLanguage);
    final Evaluation evaluation = Factory.evaluation(examDate, examDateLanguage);
    entityManager.persist(evaluation);
    final EvaluationOrder evaluationOrder = Factory.evaluationOrder(evaluation);
    entityManager.persist(evaluationOrder);
    for (final Subtest subtest : subtests) {
      evaluationOrder.getSubtests().add(Factory.evaluationOrderSubtest(evaluationOrder, subtest));
      entityManager.persist(evaluationOrder.getSubtests().getLast());
    }
    final EvaluationPayment evaluationPayment = Factory.evaluationPayment(evaluationOrder);
    evaluationPayment.setReference("YKI-EVAL123456000000001");
    evaluationPayment.setAmount(new BigDecimal("110.00"));
    evaluationPayment.setPaidAt(LocalDateTime.of(2026, 7, 2, 10, 0));
    entityManager.persist(evaluationPayment);
    entityManager.flush();

    return evaluationPayment;
  }

  private Email emailOfType(final EmailType emailType) {
    final List<Email> emails = emailRepository.findAll().stream().filter(e -> e.getEmailType() == emailType).toList();
    assertEquals(1, emails.size());

    return emails.get(0);
  }

  @Test
  public void testCustomerEmailIsInPaymentLanguageWithReceipt() throws IOException {
    final Locale locale = LocalisationUtil.LOCALE_SV;
    final EvaluationPayment evaluationPayment = persistPaidPayment(Subtest.READING, Subtest.WRITING);

    evaluationEmailService.sendEvaluationPaymentSuccessEmails(
      evaluationPayment.getEvaluationOrder(),
      evaluationPayment,
      locale
    );

    final Email email = emailOfType(EmailType.EVALUATION_PAYMENT_SUCCESS);
    assertEquals("matti@example.com", email.getRecipientAddress());
    assertEquals("Matti Juhani Meikäläinen", email.getRecipientName());
    assertEquals(
      LocalisationUtil.translate(locale, "email.evaluation_payment_success.subject") +
      ": " +
      LocalisationUtil.translate(locale, "common.language.fin") +
      " " +
      LocalisationUtil.translate(locale, "common.level.basic").toLowerCase(locale) +
      ", 15.06.2026",
      email.getSubject()
    );
    assertTrue(
      email.getBody().contains(LocalisationUtil.translate(locale, "email.evaluation_payment_success.content.line1"))
    );
    assertTrue(email.getBody().contains(LocalisationUtil.translate(locale, "registration.description.read")));
    assertTrue(email.getBody().contains("01.07.2026"));
    assertTrue(email.getBody().contains("110,00"));

    assertEquals(1, email.getAttachments().size());
    final EmailAttachment attachment = email.getAttachments().get(0);
    assertEquals("YKI-EVAL123456000000001.pdf", attachment.getName());
    assertEquals("application/pdf", attachment.getContentType());
    final String receipt = pdfText(attachment.getData());
    assertTrue(receipt.contains("YKI-EVAL123456000000001"));
    assertTrue(receipt.contains("02.07.2026"));
    assertTrue(receipt.contains("Meikäläinen"));
    assertTrue(receipt.contains(LocalisationUtil.translate(locale, "email.receipt.evaluationPayment.title")));
    // reading 50 and writing 60 in application-test-postgres.yaml
    assertTrue(receipt.contains("50,00 €"));
    assertTrue(receipt.contains("60,00 €"));
    assertTrue(receipt.contains("110,00 €"));
  }

  @Test
  public void testKirjaamoEmailIsInFinnishWithOrderDetails() {
    final Locale locale = LocalisationUtil.LOCALE_FI;
    final EvaluationPayment evaluationPayment = persistPaidPayment(Subtest.SPEAKING);

    evaluationEmailService.sendEvaluationPaymentSuccessEmails(
      evaluationPayment.getEvaluationOrder(),
      evaluationPayment,
      LocalisationUtil.LOCALE_EN
    );

    final Email email = emailOfType(EmailType.EVALUATION_PAYMENT_KIRJAAMO);
    assertEquals(environment.getRequiredProperty("app.evaluation.kirjaamo-email"), email.getRecipientAddress());
    assertEquals("YKI, Suomi perustaso, 15.06.2026", email.getSubject());
    assertTrue(
      email.getBody().contains(LocalisationUtil.translate(locale, "email.evaluation_payment_kirjaamo.content.line1"))
    );
    assertTrue(email.getBody().contains(LocalisationUtil.translate(locale, "registration.description.speak")));
    assertTrue(email.getBody().contains("Matti Juhani"));
    assertTrue(email.getBody().contains("Meikäläinen"));
    assertTrue(email.getBody().contains("1990-01-01"));
    assertTrue(email.getBody().contains("matti@example.com"));
    assertTrue(email.getBody().contains("YKI-EVAL123456000000001"));
    assertTrue(email.getAttachments().isEmpty());
  }

  @Test
  public void testCustomerEmailIsSentWithoutReceiptWhenRenderingFails() throws IOException {
    doThrow(new IOException("render failed")).when(receiptRenderer).renderPdf(anyString(), any(), any());
    final EvaluationPayment evaluationPayment = persistPaidPayment(Subtest.READING);

    evaluationEmailService.sendEvaluationPaymentSuccessEmails(
      evaluationPayment.getEvaluationOrder(),
      evaluationPayment,
      LocalisationUtil.LOCALE_FI
    );

    assertTrue(emailOfType(EmailType.EVALUATION_PAYMENT_SUCCESS).getAttachments().isEmpty());
  }

  private static String pdfText(final byte[] pdfBytes) throws IOException {
    try (final PDDocument pdf = Loader.loadPDF(pdfBytes)) {
      return new PDFTextStripper().getText(pdf);
    }
  }
}
