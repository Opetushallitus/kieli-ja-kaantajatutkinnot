package fi.oph.yki.api.clerk;

import fi.oph.yki.api.dto.clerk.ClerkPaymentReportDTO;
import fi.oph.yki.api.dto.clerk.ClerkPaymentReportRequestDTO;
import fi.oph.yki.service.ClerkPaymentReportService;
import fi.oph.yki.util.exception.APIException;
import fi.oph.yki.util.exception.APIExceptionType;
import fi.oph.yki.view.PaymentReportXlsxView;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.view.document.AbstractXlsxView;

@RestController
@RequestMapping(value = "/v2/api/clerk/paymentReport")
public class ClerkPaymentReportController {

  private static final String TAG = "Payment report API";

  @Resource
  private ClerkPaymentReportService clerkPaymentReportService;

  @GetMapping("/excel")
  @Operation(tags = TAG, summary = "Download payment report as Excel")
  public AbstractXlsxView getPaymentReportExcel(@ModelAttribute @Valid final ClerkPaymentReportRequestDTO request) {
    if (request.from().isAfter(request.to())) {
      throw new APIException(APIExceptionType.PAYMENT_REPORT_INVALID_DATE_ORDER);
    }
    final ClerkPaymentReportDTO report = clerkPaymentReportService.getPaymentReport(request);
    return new PaymentReportXlsxView(report, request.from(), request.to(), true);
  }
}
