package it.gov.pagopa.emd.ar.backoffice.connector.selfcare;

import static reactor.core.Exceptions.isRetryExhausted;

import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.SelfcareStatusDTO;
import it.gov.pagopa.emd.ar.backoffice.config.WebClientRetrySpecs;
import it.gov.pagopa.emd.ar.backoffice.connector.selfcare.dto.SelfcareInstitution;
import it.gov.pagopa.emd.ar.backoffice.connector.selfcare.dto.SelfcareInstitutionsResponse;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.TppNotOnSelfcareException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.codec.DecodingException;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

/**
 * WebClient-based implementation of {@link SelfcareConnector}.
 * Retrieves from Selfcare the onboarding status of an institution for the MDC product.
 *
 * <p>Calls are read-only (GET), so transient network failures are retried.
 */
@Service
public class SelfcareConnectorImpl implements SelfcareConnector {

	private static final String GET_TPP_BY_ENTITY_ID_PATH = "/institutions";
	private static final String SERVICE_NAME = "TPP_SERVICE";
	private static final String OPERATION_NAME = "getTppOnSelfcare";

	private final String mdcProductId;

	private final WebClient webClient;

	public SelfcareConnectorImpl(WebClient.Builder webClientBuilder,
		@Value("${rest.client.selfcare.base-url}") String baseUrl,
		@Value("${rest.client.selfcare.api-key}") String apiKey,
		@Value("${rest.client.selfcare.mdc-product-id}") String mdcProductId) {
		this.webClient = webClientBuilder.baseUrl(baseUrl)
			.defaultHeader("Ocp-Apim-Subscription-Key", apiKey).build();
		this.mdcProductId = mdcProductId;
	}

	@Override
	public Mono<SelfcareStatusDTO> getTppOnSelfcareByEntityId(String entityId) {
		if (entityId == null || entityId.isBlank()) {
			return Mono.error(new IllegalArgumentException("entityId must not be blank"));
		}

		return webClient.get()
			.uri(uriBuilder -> uriBuilder.path(GET_TPP_BY_ENTITY_ID_PATH)
				.queryParam("taxCode", entityId).build())
			.retrieve()
			.bodyToMono(SelfcareInstitutionsResponse.class)
			.retryWhen(WebClientRetrySpecs.transientNetwork())
			.switchIfEmpty(Mono.error(
				new ExternalServiceException(SERVICE_NAME, OPERATION_NAME, "empty body")))
			.flatMap(response -> {
				List<SelfcareInstitution> institutions = response.getInstitutions();
				if (institutions == null) {
					return Mono.error(new ExternalServiceException(
						SERVICE_NAME, OPERATION_NAME, "institutions missing"));
				}
				String status = findMdcStatus(institutions).orElse(null);
				if (status == null) {
					return Mono.error(new TppNotOnSelfcareException(entityId));
				}
				return Mono.just(new SelfcareStatusDTO(status));
			})
			.onErrorMap(ex -> ex instanceof WebClientResponseException
					|| ex instanceof WebClientRequestException
					|| ex instanceof DecodingException
					|| isRetryExhausted(ex),
				ex -> {
					Throwable failure = isRetryExhausted(ex) ? ex.getCause() : ex;
					String detail = failure instanceof WebClientResponseException responseEx
						? "upstream status=" + responseEx.getStatusCode().value()
						: "upstream request failed";
					return new ExternalServiceException(SERVICE_NAME, OPERATION_NAME, detail);
				});
	}

	private Optional<String> findMdcStatus(List<SelfcareInstitution> institutions) {
		List<String> statuses = institutions.stream()
			.filter(i -> i.getOnboarding() != null)
			.flatMap(i -> i.getOnboarding().stream())
			.filter(o -> mdcProductId.equals(o.getProductId()))
			.map(o -> Objects.toString(o.getStatus(), "UNKNOWN"))
			.toList();

		return statuses.stream()
			.filter("ACTIVE"::equalsIgnoreCase)
			.findFirst()
			.or(() -> statuses.stream().findFirst());
	}

}
