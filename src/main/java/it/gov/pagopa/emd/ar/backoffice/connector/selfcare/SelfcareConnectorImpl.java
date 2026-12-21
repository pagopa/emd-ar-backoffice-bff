package it.gov.pagopa.emd.ar.backoffice.connector.selfcare;

import it.gov.pagopa.emd.ar.backoffice.config.WebClientRetrySpecs;
import it.gov.pagopa.emd.ar.backoffice.connector.selfcare.dto.SelfcareInstitution;
import it.gov.pagopa.emd.ar.backoffice.connector.selfcare.dto.SelfcareInstitutionsResponse;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.TppNotOnSelfcareException;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

/**
 * Implementation of {@link SelfcareConnector} that uses Spring's WebClient
 * to interact with the external service of selfcare
 *
 * <p>The injected {@link WebClient.Builder} is a <em>prototype</em> bean pre-wired
 * with the application-wide {@link reactor.netty.http.client.HttpClient} (including
 * connect / read / write / response timeouts and the shared connection pool).
 *
 * <p>Retry strategy: POST is non-idempotent, so only TCP-handshake failures are
 * retried via {@link WebClientRetrySpecs#connectFailureOnly()}. This guarantees
 * that the request is never delivered twice.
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
	public Mono<Void> getTppOnSelfcareByEntityId(String entityId) {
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
				return hasActiveMdcOnboarding(institutions)
					? Mono.empty()
					: Mono.error(new TppNotOnSelfcareException(entityId));
			})
			.onErrorMap(WebClientResponseException.class,
				ex -> new ExternalServiceException(SERVICE_NAME, OPERATION_NAME,
					"upstream status=" + ex.getStatusCode().value()))
			.then();
	}

	private boolean hasActiveMdcOnboarding(List<SelfcareInstitution> institutions) {
		return institutions.stream()
			.filter(i -> i.getOnboarding() != null)
			.flatMap(i -> i.getOnboarding().stream())
			.anyMatch(o -> mdcProductId.equals(o.getProductId())
				&& "ACTIVE".equalsIgnoreCase(o.getStatus()));
	}

}
