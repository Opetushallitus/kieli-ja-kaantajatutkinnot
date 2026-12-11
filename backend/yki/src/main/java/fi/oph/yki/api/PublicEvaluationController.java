package fi.oph.yki.api;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

import fi.oph.yki.api.dto.PublicEvaluationOrderCreateDTO;
import fi.oph.yki.api.dto.PublicEvaluationOrderCreatedDTO;
import fi.oph.yki.api.dto.PublicEvaluationOrderDTO;
import fi.oph.yki.api.dto.PublicEvaluationPeriodDTO;
import fi.oph.yki.api.dto.PublicEvaluationPeriodsResponseDTO;
import fi.oph.yki.model.type.AppLocale;
import fi.oph.yki.service.PublicEvaluationService;
import fi.oph.yki.util.exception.APIException;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(value = "/v2/api/public/evaluation", produces = APPLICATION_JSON_VALUE)
@ConditionalOnProperty(name = "app.v2.enabled", havingValue = "true")
public class PublicEvaluationController {

  private static final Logger LOG = LoggerFactory.getLogger(PublicEvaluationController.class);

  @Resource
  private PublicEvaluationService publicEvaluationService;

  @GetMapping
  public PublicEvaluationPeriodsResponseDTO getEvaluationPeriods() {
    return PublicEvaluationPeriodsResponseDTO
      .builder()
      .evaluationPeriods(publicEvaluationService.getUpcomingEvaluationPeriods())
      .build();
  }

  @GetMapping(path = "/{id:\\d+}")
  public PublicEvaluationPeriodDTO getEvaluationPeriod(@PathVariable final long id) {
    return publicEvaluationService.getEvaluationPeriod(id);
  }

  @PostMapping(path = "/{id:\\d+}/order", consumes = APPLICATION_JSON_VALUE)
  public PublicEvaluationOrderCreatedDTO createEvaluationOrder(
    @PathVariable final long id,
    @RequestParam final Optional<String> lang,
    @RequestBody @Valid final PublicEvaluationOrderCreateDTO orderDTO
  ) {
    return publicEvaluationService.createEvaluationOrder(id, orderDTO, AppLocale.fromString(lang.orElse(null)));
  }

  @GetMapping(path = "/order/{id:\\d+}")
  public PublicEvaluationOrderDTO getEvaluationOrder(@PathVariable final long id) {
    return publicEvaluationService.getEvaluationOrder(id);
  }

  @GetMapping(path = "/payment/success")
  public void evaluationPaymentSuccess(
    @RequestParam final Map<String, String> paymentParams,
    @RequestParam final Optional<String> lang,
    @RequestParam final Optional<Boolean> callback,
    final HttpServletResponse httpResponse
  ) throws IOException {
    final AppLocale appLocale = AppLocale.fromString(lang.orElse(null));
    final boolean isCallback = callback.orElse(false);

    try {
      final long evaluationOrderId = publicEvaluationService.completeEvaluationPayment(paymentParams, appLocale);

      if (isCallback) {
        httpResponse.setStatus(HttpStatus.OK.value());
      } else {
        httpResponse.sendRedirect(
          publicEvaluationService.getEvaluationPaymentSuccessRedirectUrl(appLocale, evaluationOrderId)
        );
      }
    } catch (final Exception e) {
      if (e instanceof final APIException apiException) {
        LOG.warn("Completing evaluation payment failed: {}", apiException.getExceptionType());
      } else {
        LOG.error("Completing evaluation payment failed", e);
      }

      if (isCallback) {
        httpResponse.setStatus(HttpStatus.BAD_REQUEST.value());
      } else {
        httpResponse.sendRedirect(publicEvaluationService.getEvaluationPaymentErrorRedirectUrl(appLocale));
      }
    }
  }

  @GetMapping(path = "/payment/cancel")
  public void evaluationPaymentCancel(
    @RequestParam final Map<String, String> paymentParams,
    @RequestParam final Optional<String> lang,
    @RequestParam final Optional<Boolean> callback,
    final HttpServletResponse httpResponse
  ) throws IOException {
    final AppLocale appLocale = AppLocale.fromString(lang.orElse(null));
    final Optional<Long> evaluationOrderId = publicEvaluationService.getCancelledEvaluationOrderId(paymentParams);

    if (callback.orElse(false)) {
      httpResponse.setStatus(evaluationOrderId.isPresent() ? HttpStatus.OK.value() : HttpStatus.BAD_REQUEST.value());
    } else {
      httpResponse.sendRedirect(
        evaluationOrderId
          .map(id -> publicEvaluationService.getEvaluationPaymentCancelRedirectUrl(appLocale, id))
          .orElseGet(() -> publicEvaluationService.getEvaluationPaymentErrorRedirectUrl(appLocale))
      );
    }
  }
}
