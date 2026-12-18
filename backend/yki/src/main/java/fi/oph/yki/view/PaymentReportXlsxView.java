package fi.oph.yki.view;

import static fi.oph.yki.view.ExamSessionXlsxView.createExcelHeader;
import static fi.oph.yki.view.ExamSessionXlsxView.setFilenameHeader;
import static fi.oph.yki.view.ExamSessionXlsxView.setNullableValue;

import fi.oph.yki.api.dto.clerk.ClerkPaymentReportDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportOrganizerSummaryDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportRowDTO;
import fi.oph.yki.model.type.RegistrationState;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import lombok.NonNull;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.streaming.SXSSFSheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.servlet.view.document.AbstractXlsxView;

public class PaymentReportXlsxView extends AbstractXlsxView {

  private static final Logger LOG = LoggerFactory.getLogger(PaymentReportXlsxView.class);

  private static final int ROW_WINDOW_SIZE = 100;
  private static final int COLUMN_WIDTH_SAMPLE_SIZE = 100;
  private static final int MAX_COLUMN_WIDTH = 60 * 256;

  private static final List<String> HEADERS = List.of(
    "Järjestäjä",
    "Sukunimi",
    "Etunimet",
    "Sähköpostiosoite",
    "Tila",
    "Maksun aikaleima",
    "Koepäivä",
    "Alkuperäinen koepäivä",
    "Kieli",
    "Taso",
    "Tekstin ymmärtäminen",
    "Puheen ymmärtäminen",
    "Puhuminen",
    "Kirjoittaminen",
    "Maksun yksilöintitunnus",
    "Järjestäjäkorvaus (€)"
  );

  private static final List<String> SUMMARY_HEADERS = List.of(
    "Järjestäjä",
    "Ilmoittautumisia (kpl)",
    "Laskutusoikeus yhteensä (€)"
  );

  private static final List<String> FREE_REGISTRATION_HEADERS = List.of(
    "Maksuttomuuden lähde",
    "Ulkomainen tutkinto",
    "Ylioppilastutkinto",
    "EB-tutkinto",
    "DIA-tutkinto",
    "Korkeakoulututkinto",
    "Korkeakouluopinnot"
  );

  private final ClerkPaymentReportDTO report;
  private final LocalDate from;
  private final LocalDate to;
  private final boolean isClerkReport;

  public PaymentReportXlsxView(
    final ClerkPaymentReportDTO report,
    final LocalDate from,
    final LocalDate to,
    final boolean isClerkReport
  ) {
    this.report = report;
    this.from = from;
    this.to = to;
    this.isClerkReport = isClerkReport;
  }

  @Override
  protected Workbook createWorkbook(
    final @NonNull Map<String, Object> model,
    final @NonNull HttpServletRequest request
  ) {
    final SXSSFWorkbook workbook = new SXSSFWorkbook(ROW_WINDOW_SIZE);
    workbook.setCompressTempFiles(true);
    return workbook;
  }

  @Override
  protected void renderWorkbook(final @NonNull Workbook workbook, final @NonNull HttpServletResponse response)
    throws IOException {
    // Spring's default renderer only closes the workbook after a successful write.
    try (workbook) {
      final long startedAt = System.nanoTime();
      workbook.write(response.getOutputStream());
      LOG.info(
        "Payment report workbook written in {}s",
        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt) / 1000.0
      );
    }
  }

  @Override
  protected void buildExcelDocument(
    final @NonNull Map<String, Object> model,
    final @NonNull Workbook workbook,
    final @NonNull HttpServletRequest request,
    final @NonNull HttpServletResponse response
  ) {
    final String filename = isClerkReport
      ? String.format("YKI_tutkintomaksut_%s_%s.xlsx", from, to)
      : String.format("YKI_tutkintomaksut_%s.xlsx", LocalDate.now());
    setFilenameHeader(response, filename);
    response.setHeader("Cache-Control", "no-cache, no-store, private, max-age=0, must-revalidate");
    final long startedAt = System.nanoTime();
    LOG.info(
      "Building payment report workbook: {} rows, {} organisers",
      report.rows().size(),
      report.organizerSummaries().size()
    );
    try {
      writeExcel(workbook);
      LOG.info(
        "Payment report workbook built in {}s",
        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt) / 1000.0
      );
    } catch (final RuntimeException | Error e) {
      // renderWorkbook is never called if building the document fails.
      try {
        workbook.close();
      } catch (final IOException closeError) {
        e.addSuppressed(closeError);
      }
      throw e;
    }
  }

  private void writeExcel(final Workbook workbook) {
    final CellStyle amountStyle = workbook.createCellStyle();
    amountStyle.setDataFormat(workbook.createDataFormat().getFormat("0.00"));

    writeRegistrations(workbook, amountStyle);
    writeOrganizerSummaries(workbook, amountStyle);
  }

  private void writeRegistrations(final Workbook workbook, final CellStyle amountStyle) {
    final Sheet sheet = workbook.createSheet("Tutkintomaksut");

    final List<String> headers = new ArrayList<>(HEADERS);
    if (isClerkReport) {
      headers.addAll(FREE_REGISTRATION_HEADERS);
    } else {
      headers.remove("Maksun aikaleima");
      headers.remove("Maksun yksilöintitunnus");
    }
    createExcelHeader(workbook, sheet, headers);
    ((SXSSFSheet) sheet).trackAllColumnsForAutoSizing();

    for (int i = 0; i < report.rows().size(); i++) {
      final Row row = sheet.createRow(i + 1);
      final ClerkPaymentReportRowDTO data = report.rows().get(i);

      int ci = 0;
      setNullableValue(row.createCell(ci), data.organizer());
      setNullableValue(row.createCell(++ci), data.lastName());
      setNullableValue(row.createCell(++ci), data.firstName());
      setNullableValue(row.createCell(++ci), data.email());
      row
        .createCell(++ci)
        .setCellValue(
          data
            .registrationStates()
            .stream()
            .map(PaymentReportXlsxView::formatRegistrationState)
            .collect(Collectors.joining(", "))
        );
      if (isClerkReport) {
        setNullableValue(row.createCell(++ci), data.paidAt());
      }
      setNullableValue(row.createCell(++ci), data.examDate() != null ? data.examDate().toString() : null);
      setNullableValue(
        row.createCell(++ci),
        data.originalExamDate() != null ? data.originalExamDate().toString() : null
      );
      setNullableValue(row.createCell(++ci), data.examLanguage());
      setNullableValue(row.createCell(++ci), data.examLevel());
      row.createCell(++ci).setCellValue(data.partialExamRead());
      row.createCell(++ci).setCellValue(data.partialExamListen());
      row.createCell(++ci).setCellValue(data.partialExamSpeak());
      row.createCell(++ci).setCellValue(data.partialExamWrite());
      if (isClerkReport) {
        setNullableValue(row.createCell(++ci), data.reference());
      }
      setAmount(row.createCell(++ci), data.organizerCompensation(), amountStyle);
      if (isClerkReport) {
        setNullableValue(row.createCell(++ci), data.frSource());
        row.createCell(++ci).setCellValue(formatBoolean(data.frIsForeign()));
        row.createCell(++ci).setCellValue(formatBoolean(data.frMatriculationExam()));
        row.createCell(++ci).setCellValue(formatBoolean(data.frEb()));
        row.createCell(++ci).setCellValue(formatBoolean(data.frDia()));
        row.createCell(++ci).setCellValue(formatBoolean(data.frHigherEducationConcluded()));
        row.createCell(++ci).setCellValue(formatBoolean(data.frHigherEducationEnrolled()));
      }
      finishColumnSizingSample(sheet, headers, i);
    }

    if (report.rows().size() < COLUMN_WIDTH_SAMPLE_SIZE) {
      finishColumnSizing(sheet, headers);
    }
  }

  private void writeOrganizerSummaries(final Workbook workbook, final CellStyle amountStyle) {
    final Sheet sheet = workbook.createSheet("Laskutusoikeus");

    createExcelHeader(workbook, sheet, SUMMARY_HEADERS);
    ((SXSSFSheet) sheet).trackAllColumnsForAutoSizing();

    for (int i = 0; i < report.organizerSummaries().size(); i++) {
      final Row row = sheet.createRow(i + 1);
      final ClerkPaymentReportOrganizerSummaryDTO data = report.organizerSummaries().get(i);

      int ci = 0;
      setNullableValue(row.createCell(ci), data.organizer());
      row.createCell(++ci).setCellValue(data.registrationCount());
      setAmount(row.createCell(++ci), data.organizerCompensation(), amountStyle);
      finishColumnSizingSample(sheet, SUMMARY_HEADERS, i);
    }

    if (report.organizerSummaries().size() < COLUMN_WIDTH_SAMPLE_SIZE) {
      finishColumnSizing(sheet, SUMMARY_HEADERS);
    }
  }

  private static void finishColumnSizingSample(final Sheet sheet, final List<String> headers, final int rowIndex) {
    if (rowIndex == COLUMN_WIDTH_SAMPLE_SIZE - 1) {
      finishColumnSizing(sheet, headers);
    }
  }

  private static void finishColumnSizing(final Sheet sheet, final List<String> headers) {
    // Measuring every cell is expensive. Use the header and first rows, then stop tracking widths.
    for (int i = 0; i < headers.size(); i++) {
      sheet.autoSizeColumn(i);
      sheet.setColumnWidth(i, Math.min(MAX_COLUMN_WIDTH, sheet.getColumnWidth(i)));
    }
    ((SXSSFSheet) sheet).untrackAllColumnsForAutoSizing();
  }

  private static String formatRegistrationState(final RegistrationState state) {
    return switch (state) {
      case COMPLETED -> "Maksanut";
      case PAID_AND_CANCELLED -> "Maksanut ja Peruttu";
      default -> throw new IllegalArgumentException("Unexpected registration state in payment report: " + state);
    };
  }

  private static String formatBoolean(final Boolean value) {
    return value == null ? "-" : value ? "Kyllä" : "Ei";
  }

  private static void setAmount(final Cell cell, final BigDecimal amount, final CellStyle amountStyle) {
    cell.setCellValue(amount.doubleValue());
    cell.setCellStyle(amountStyle);
  }
}
