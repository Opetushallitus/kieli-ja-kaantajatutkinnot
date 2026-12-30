package fi.oph.yki.view;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import fi.oph.yki.api.dto.clerk.ClerkPaymentReportDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportOrganizerSummaryDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportRowDTO;
import fi.oph.yki.model.type.RegistrationState;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.util.DefaultTempFileCreationStrategy;
import org.apache.poi.util.TempFile;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class PaymentReportXlsxViewTest {

  @TempDir
  private Path temporaryFiles;

  @BeforeEach
  void useIsolatedTemporaryDirectory() {
    TempFile.setThreadLocalTempFileCreationStrategy(new DefaultTempFileCreationStrategy(temporaryFiles.toFile()));
  }

  @AfterEach
  void removesTemporaryFiles() throws IOException {
    TempFile.setThreadLocalTempFileCreationStrategy(null);
    try (final var files = Files.list(temporaryFiles)) {
      assertEquals(List.of(), files.toList());
    }
  }

  @Test
  void removesTemporaryFilesWhenBuildingWorkbookFails() {
    final var report = reportWithState(RegistrationState.STARTED);
    final var view = new PaymentReportXlsxView(report, LocalDate.now(), LocalDate.now(), true);

    assertThrows(
      IllegalArgumentException.class,
      () -> view.render(Map.of(), new MockHttpServletRequest(), new MockHttpServletResponse())
    );
  }

  @Test
  void removesTemporaryFilesWhenResponseFails() throws Exception {
    final var response = mock(HttpServletResponse.class);
    when(response.getOutputStream()).thenThrow(new IOException("Client disconnected"));
    final var view = new PaymentReportXlsxView(
      reportWithState(RegistrationState.COMPLETED),
      LocalDate.now(),
      LocalDate.now(),
      true
    );

    assertThrows(IOException.class, () -> view.render(Map.of(), new MockHttpServletRequest(), response));
  }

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
            .registrationStates(List.of(RegistrationState.COMPLETED, RegistrationState.PAID_AND_CANCELLED))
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
            .frSource("Asiakas")
            .frMatriculationExam(true)
            .build(),
          ClerkPaymentReportRowDTO
            .builder()
            .registrationStates(List.of(RegistrationState.COMPLETED))
            .organizerCompensation(BigDecimal.ZERO)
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
    new PaymentReportXlsxView(report, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30), false)
      .render(Map.of(), new MockHttpServletRequest(), response);

    assertEquals(
      "attachment; filename=\"YKI_tutkintomaksut_" + LocalDate.now() + ".xlsx\"",
      response.getHeader("Content-Disposition")
    );

    try (final XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
      assertEquals(
        List.of(
          "Järjestäjä",
          "Sukunimi",
          "Etunimet",
          "Sähköpostiosoite",
          "Tila",
          "Koepäivä",
          "Alkuperäinen koepäivä",
          "Kieli",
          "Taso",
          "Tekstin ymmärtäminen",
          "Puheen ymmärtäminen",
          "Puhuminen",
          "Kirjoittaminen",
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
          "Maksanut, Maksanut ja Peruttu",
          "2026-06-15",
          "",
          "suomi",
          "Keskitaso",
          "1",
          "0",
          "1",
          "0",
          "66.50"
        ),
        cellTexts(workbook.getSheet("Tutkintomaksut").getRow(1))
      );
      assertEquals(66.5, workbook.getSheet("Tutkintomaksut").getRow(1).getCell(13).getNumericCellValue());
      assertEquals("Maksanut", cellTexts(workbook.getSheet("Tutkintomaksut").getRow(2)).get(4));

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

  @Test
  void clerkWorkbookIncludesFreeRegistrationDetailsAndMissingValues() throws Exception {
    final ClerkPaymentReportDTO report = ClerkPaymentReportDTO
      .builder()
      .rows(
        List.of(
          ClerkPaymentReportRowDTO
            .builder()
            .organizerCompensation(new BigDecimal("75"))
            .registrationStates(List.of(RegistrationState.COMPLETED, RegistrationState.PAID_AND_CANCELLED))
            .paidAt("2026-03-15 10:30:00, 2026-03-16 11:00:00")
            .reference("YKI-EXAM-1, YKI-EXAM-2")
            .frSource("KOSKI, Asiakas")
            .frIsForeign(null)
            .frMatriculationExam(true)
            .frEb(false)
            .frDia(true)
            .frHigherEducationConcluded(false)
            .frHigherEducationEnrolled(true)
            .build(),
          ClerkPaymentReportRowDTO
            .builder()
            .organizerCompensation(new BigDecimal("100"))
            .registrationStates(List.of(RegistrationState.PAID_AND_CANCELLED))
            .build()
        )
      )
      .organizerSummaries(List.of())
      .build();
    final MockHttpServletResponse response = new MockHttpServletResponse();
    new PaymentReportXlsxView(report, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30), true)
      .render(Map.of(), new MockHttpServletRequest(), response);

    assertEquals(
      "attachment; filename=\"YKI_tutkintomaksut_2026-06-01_2026-06-30.xlsx\"",
      response.getHeader("Content-Disposition")
    );

    try (final XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
      final var sheet = workbook.getSheet("Tutkintomaksut");
      assertEquals(23, sheet.getRow(0).getLastCellNum());
      assertEquals("Tila", cellTexts(sheet.getRow(0)).get(4));
      assertEquals("Maksun aikaleima", cellTexts(sheet.getRow(0)).get(5));
      assertEquals("Maksun yksilöintitunnus", cellTexts(sheet.getRow(0)).get(14));
      assertEquals("Maksanut, Maksanut ja Peruttu", cellTexts(sheet.getRow(1)).get(4));
      assertEquals("Maksanut ja Peruttu", cellTexts(sheet.getRow(2)).get(4));
      assertEquals("2026-03-15 10:30:00, 2026-03-16 11:00:00", cellTexts(sheet.getRow(1)).get(5));
      assertEquals("YKI-EXAM-1, YKI-EXAM-2", cellTexts(sheet.getRow(1)).get(14));
      assertEquals(
        List.of(
          "Maksuttomuuden lähde",
          "Ulkomainen tutkinto",
          "Ylioppilastutkinto",
          "EB-tutkinto",
          "DIA-tutkinto",
          "Korkeakoulututkinto",
          "Korkeakouluopinnot"
        ),
        cellTexts(sheet.getRow(0)).subList(16, 23)
      );
      assertEquals(
        List.of("KOSKI, Asiakas", "-", "Kyllä", "Ei", "Kyllä", "Ei", "Kyllä"),
        cellTexts(sheet.getRow(1)).subList(16, 23)
      );
      assertEquals(List.of("", "-", "-", "-", "-", "-", "-"), cellTexts(sheet.getRow(2)).subList(16, 23));
      assertEquals(75, sheet.getRow(1).getCell(15).getNumericCellValue());
      assertEquals(100, sheet.getRow(2).getCell(15).getNumericCellValue());
      assertEquals(3, workbook.getSheet("Laskutusoikeus").getRow(0).getLastCellNum());
    }
  }

  private static ClerkPaymentReportDTO reportWithState(final RegistrationState state) {
    return ClerkPaymentReportDTO
      .builder()
      .rows(
        List.of(
          ClerkPaymentReportRowDTO
            .builder()
            .registrationStates(List.of(state))
            .organizerCompensation(BigDecimal.ZERO)
            .build()
        )
      )
      .organizerSummaries(List.of())
      .build();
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
