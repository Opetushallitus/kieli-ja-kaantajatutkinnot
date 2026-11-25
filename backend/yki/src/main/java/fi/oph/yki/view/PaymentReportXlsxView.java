package fi.oph.yki.view;

import static fi.oph.yki.view.ExamSessionXlsxView.autoresizeExcelColumns;
import static fi.oph.yki.view.ExamSessionXlsxView.createExcelHeader;
import static fi.oph.yki.view.ExamSessionXlsxView.setFilenameHeader;
import static fi.oph.yki.view.ExamSessionXlsxView.setNullableValue;

import fi.oph.yki.api.dto.clerk.ClerkPaymentReportDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportOrganizerSummaryDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportRowDTO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.NonNull;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.web.servlet.view.document.AbstractXlsxView;

public class PaymentReportXlsxView extends AbstractXlsxView {

  private static final List<String> HEADERS = List.of(
    "Järjestäjä",
    "Sukunimi",
    "Etunimet",
    "Sähköpostiosoite",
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

  private final ClerkPaymentReportDTO report;
  private final LocalDate from;
  private final LocalDate to;

  public PaymentReportXlsxView(final ClerkPaymentReportDTO report, final LocalDate from, final LocalDate to) {
    this.report = report;
    this.from = from;
    this.to = to;
  }

  @Override
  protected void buildExcelDocument(
    final @NonNull Map<String, Object> model,
    final @NonNull Workbook workbook,
    final @NonNull HttpServletRequest request,
    final @NonNull HttpServletResponse response
  ) {
    setFilenameHeader(response, String.format("YKI_tutkintomaksut_%s_%s.xlsx", from, to));
    response.setHeader("Cache-Control", "no-cache, no-store, private, max-age=0, must-revalidate");
    writeExcel(workbook);
  }

  private void writeExcel(final Workbook workbook) {
    final CellStyle amountStyle = workbook.createCellStyle();
    amountStyle.setDataFormat(workbook.createDataFormat().getFormat("0.00"));

    writeRegistrations(workbook, amountStyle);
    writeOrganizerSummaries(workbook, amountStyle);
  }

  private void writeRegistrations(final Workbook workbook, final CellStyle amountStyle) {
    final Sheet sheet = workbook.createSheet("Tutkintomaksut");

    createExcelHeader((XSSFWorkbook) workbook, sheet, HEADERS);

    for (int i = 0; i < report.rows().size(); i++) {
      final Row row = sheet.createRow(i + 1);
      final ClerkPaymentReportRowDTO data = report.rows().get(i);

      int ci = 0;
      setNullableValue(row.createCell(ci), data.organizer());
      setNullableValue(row.createCell(++ci), data.lastName());
      setNullableValue(row.createCell(++ci), data.firstName());
      setNullableValue(row.createCell(++ci), data.email());
      setNullableValue(row.createCell(++ci), data.paidAt());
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
      setNullableValue(row.createCell(++ci), data.reference());
      setAmount(row.createCell(++ci), data.organizerCompensation(), amountStyle);
    }

    autoresizeExcelColumns(sheet, HEADERS);
  }

  private void writeOrganizerSummaries(final Workbook workbook, final CellStyle amountStyle) {
    final Sheet sheet = workbook.createSheet("Laskutusoikeus");

    createExcelHeader((XSSFWorkbook) workbook, sheet, SUMMARY_HEADERS);

    for (int i = 0; i < report.organizerSummaries().size(); i++) {
      final Row row = sheet.createRow(i + 1);
      final ClerkPaymentReportOrganizerSummaryDTO data = report.organizerSummaries().get(i);

      int ci = 0;
      setNullableValue(row.createCell(ci), data.organizer());
      row.createCell(++ci).setCellValue(data.registrationCount());
      setAmount(row.createCell(++ci), data.organizerCompensation(), amountStyle);
    }

    autoresizeExcelColumns(sheet, SUMMARY_HEADERS);
  }

  private static void setAmount(final Cell cell, final BigDecimal amount, final CellStyle amountStyle) {
    cell.setCellValue(amount.doubleValue());
    cell.setCellStyle(amountStyle);
  }
}
