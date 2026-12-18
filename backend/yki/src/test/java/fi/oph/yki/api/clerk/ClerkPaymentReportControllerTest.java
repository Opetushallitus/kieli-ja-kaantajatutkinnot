package fi.oph.yki.api.clerk;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import fi.oph.yki.api.dto.clerk.ClerkPaymentReportDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportRequestDTO;
import fi.oph.yki.service.ClerkPaymentReportService;
import jakarta.annotation.Resource;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(ClerkPaymentReportController.class)
@WithMockUser
class ClerkPaymentReportControllerTest {

  private static final String URL = "/v2/api/clerk/paymentReport/excel";

  @Resource
  private MockMvc mockMvc;

  @MockitoBean
  private ClerkPaymentReportService clerkPaymentReportService;

  @Test
  void testSingleDayReportBindsRepeatedOrganizerParameters() throws Exception {
    final var date = LocalDate.of(2026, 6, 15);
    final var request = new ClerkPaymentReportRequestDTO(date, date, List.of("1.2.3", "1.2.4"));
    when(clerkPaymentReportService.getPaymentReport(request))
      .thenReturn(new ClerkPaymentReportDTO(List.of(), List.of()));

    mockMvc
      .perform(
        get(URL).param("from", date.toString()).param("to", date.toString()).param("organizers", "1.2.3", "1.2.4")
      )
      .andExpect(status().isOk())
      .andExpect(content().contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));

    verify(clerkPaymentReportService).getPaymentReport(request);
  }

  @Test
  void testReversedDateRangeIsRejectedBeforeGeneratingReport() throws Exception {
    mockMvc
      .perform(get(URL).param("from", "2026-06-16").param("to", "2026-06-15"))
      .andExpect(status().isBadRequest())
      .andExpect(jsonPath("$.errorCode").value("paymentReportInvalidDateOrder"));

    verifyNoInteractions(clerkPaymentReportService);
  }

  @ParameterizedTest
  @CsvSource({ ",2026-06-15", "2026-06-15,", "invalid,2026-06-15" })
  void testMissingOrMalformedDatesAreRejected(final String from, final String to) throws Exception {
    final var request = get(URL);
    if (from != null) {
      request.param("from", from);
    }
    if (to != null) {
      request.param("to", to);
    }
    mockMvc.perform(request).andExpect(status().isBadRequest());

    verifyNoInteractions(clerkPaymentReportService);
  }
}
