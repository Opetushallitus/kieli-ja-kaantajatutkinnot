package fi.oph.yki.view;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import fi.oph.yki.api.dto.clerk.ClerkPaymentReportDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportOrganizerSummaryDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportRowDTO;
import fi.oph.yki.model.type.RegistrationState;
import jakarta.servlet.ServletOutputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import java.util.zip.ZipFile;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.DelegatingServletOutputStream;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class PaymentReportLargeExportTest {

  private static final int ROW_COUNT = 100_000;

  @TempDir
  private Path directory;

  @Test
  void exportsOneHundredThousandRowsWith192MiBHeap() throws Exception {
    final Path workbook = directory.resolve("report.xlsx");
    final Path log = directory.resolve("export.log");
    final Path temporaryFiles = Files.createDirectory(directory.resolve("temporary"));
    final Process process = new ProcessBuilder(
      Path.of(System.getProperty("java.home"), "bin", "java").toString(),
      "-Xmx192m",
      "-XX:+ExitOnOutOfMemoryError",
      "-Djava.awt.headless=true",
      "-Djava.io.tmpdir=" + temporaryFiles,
      "-cp",
      System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
      ExportProcess.class.getName(),
      workbook.toString()
    )
      .redirectErrorStream(true)
      .redirectOutput(log.toFile())
      .start();
    try {
      assertTrue(process.waitFor(120, TimeUnit.SECONDS), "Export exceeded two minutes");
      assertEquals(0, process.exitValue(), () -> readLog(log));
    } finally {
      if (process.isAlive()) {
        process.destroyForcibly();
        process.waitFor(10, TimeUnit.SECONDS);
      }
    }

    // Read incrementally too: opening the result as XSSFWorkbook would undo the heap bound.
    try (
      final ZipFile zip = new ZipFile(workbook.toFile());
      final var input = zip.getInputStream(zip.getEntry("xl/worksheets/sheet1.xml"))
    ) {
      final var xml = XMLInputFactory.newFactory().createXMLStreamReader(input);
      int rows = 0;
      String cell = null;
      final StringBuilder lastName = new StringBuilder();
      try {
        while (xml.hasNext()) {
          final int event = xml.next();
          if (event == XMLStreamConstants.START_ELEMENT) {
            if (xml.getLocalName().equals("row")) {
              rows++;
            } else if (xml.getLocalName().equals("c")) {
              cell = xml.getAttributeValue(null, "r");
            }
          } else if (event == XMLStreamConstants.CHARACTERS && ("B" + (ROW_COUNT + 1)).equals(cell)) {
            lastName.append(xml.getText());
          } else if (event == XMLStreamConstants.END_ELEMENT && xml.getLocalName().equals("c")) {
            cell = null;
          }
        }
      } finally {
        xml.close();
      }
      assertEquals(ROW_COUNT + 1, rows);
      assertEquals("Henkilö-99999", lastName.toString());
    }
    try (final var files = Files.walk(temporaryFiles)) {
      assertEquals(List.of(), files.filter(Files::isRegularFile).toList());
    }
  }

  private static String readLog(final Path log) {
    try {
      return Files.readString(log);
    } catch (final IOException e) {
      return e.toString();
    }
  }

  public static class ExportProcess {

    public static void main(final String[] args) throws Exception {
      final List<ClerkPaymentReportRowDTO> rows = IntStream
        .range(0, ROW_COUNT)
        .mapToObj(index ->
          ClerkPaymentReportRowDTO
            .builder()
            .organizer("Testiorganisaatio-" + (index % 10))
            .lastName("Henkilö-" + index)
            .firstName("Testi-" + index)
            .email("person-" + index + "@example.com")
            .registrationStates(List.of(RegistrationState.COMPLETED))
            .paidAt("2026-03-15 10:30:00")
            .examDate(LocalDate.of(2026, 6, 15))
            .originalExamDate(LocalDate.of(2026, 5, 15))
            .examLanguage("suomi")
            .examLevel("Keskitaso")
            .partialExamRead(1)
            .partialExamListen(1)
            .partialExamSpeak(1)
            .partialExamWrite(1)
            .reference("YKI-EXAM-" + index)
            .organizerCompensation(new BigDecimal("66.50"))
            .frSource("KOSKI")
            .frIsForeign(false)
            .frMatriculationExam(true)
            .frEb(false)
            .frDia(false)
            .frHigherEducationConcluded(false)
            .frHigherEducationEnrolled(false)
            .build()
        )
        .toList();
      final var report = ClerkPaymentReportDTO
        .builder()
        .rows(rows)
        .organizerSummaries(
          List.of(
            ClerkPaymentReportOrganizerSummaryDTO
              .builder()
              .organizer("Testiorganisaatio")
              .registrationCount(ROW_COUNT)
              .organizerCompensation(new BigDecimal("6650000.00"))
              .build()
          )
        )
        .build();
      try (final var output = new BufferedOutputStream(Files.newOutputStream(Path.of(args[0])))) {
        final var response = new MockHttpServletResponse() {
          @Override
          public ServletOutputStream getOutputStream() {
            return new DelegatingServletOutputStream(output);
          }
        };
        new PaymentReportXlsxView(report, LocalDate.of(2023, 1, 1), LocalDate.of(2026, 12, 17), true)
          .render(Map.of(), new MockHttpServletRequest(), response);
      }
    }
  }
}
