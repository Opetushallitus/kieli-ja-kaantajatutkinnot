package fi.oph.yki.view;

import static org.junit.jupiter.api.Assertions.assertEquals;

import fi.oph.yki.api.dto.clerk.ClerkPaymentReportDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportOrganizerSummaryDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportRowDTO;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class PaymentReportXlsxViewTest {

  @Test
  void exportedWorkbookHasRegistrationsAndOrganizerSummariesOnSeparateSheets() throws Exception {
    final ClerkPaymentReportDTO report = ClerkPaymentReportDTO
      .builder()
      .rows(
        List.of(
          ClerkPaymentReportRowDTO
            .builder()
            .organizer("Testiorganisaatio")
            .lastName("Henkilö")
            .firstName("Testi")
            .email("test@example.com")
            .paidAt("2026-03-15 10:30:00")
            .examDate(LocalDate.of(2026, 6, 15))
            .examLanguage("suomi")
            .examLevel("Keskitaso")
            .partialExamRead(1)
            .partialExamListen(0)
            .partialExamSpeak(1)
            .partialExamWrite(0)
            .reference("YKI-EXAM-1")
            .organizerCompensation(new BigDecimal("66.50"))
            .build()
        )
      )
      .organizerSummaries(
        List.of(
          ClerkPaymentReportOrganizerSummaryDTO
            .builder()
            .organizer("Testiorganisaatio")
            .registrationCount(2)
            .organizerCompensation(new BigDecimal("66.50"))
            .build()
        )
      )
      .build();

    final MockHttpServletResponse response = new MockHttpServletResponse();
    new PaymentReportXlsxView(report, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30))
      .render(Map.of(), new MockHttpServletRequest(), response);

    assertEquals(
      "attachment; filename=\"YKI_tutkintomaksut_2026-06-01_2026-06-30.xlsx\"",
      response.getHeader("Content-Disposition")
    );

    try (final XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
      assertEquals(
        List.of(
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
        ),
        cellTexts(workbook.getSheet("Tutkintomaksut").getRow(0))
      );
      assertEquals(
        List.of(
          "Testiorganisaatio",
          "Henkilö",
          "Testi",
          "test@example.com",
          "2026-03-15 10:30:00",
          "2026-06-15",
          "",
          "suomi",
          "Keskitaso",
          "1",
          "0",
          "1",
          "0",
          "YKI-EXAM-1",
          "66.50"
        ),
        cellTexts(workbook.getSheet("Tutkintomaksut").getRow(1))
      );
      assertEquals(66.5, workbook.getSheet("Tutkintomaksut").getRow(1).getCell(14).getNumericCellValue());

      assertEquals(
        List.of("Järjestäjä", "Ilmoittautumisia (kpl)", "Laskutusoikeus yhteensä (€)"),
        cellTexts(workbook.getSheet("Laskutusoikeus").getRow(0))
      );
      assertEquals(
        List.of("Testiorganisaatio", "2", "66.50"),
        cellTexts(workbook.getSheet("Laskutusoikeus").getRow(1))
      );
    }
  }

  private static List<String> cellTexts(final Row row) {
    final DataFormatter formatter = new DataFormatter(Locale.ROOT);
    final List<String> texts = new ArrayList<>();
    for (int i = 0; i < row.getLastCellNum(); i++) {
      texts.add(formatter.formatCellValue(row.getCell(i)));
    }
    return texts;
  }
}
