package it.gov.pagopa.emd.ar.backoffice.connector.selfcare;

import it.gov.pagopa.emd.ar.backoffice.config.WebClientRetrySpecs;
import it.gov.pagopa.emd.ar.backoffice.connector.selfcare.dto.SelfcareInstitution;
import it.gov.pagopa.emd.ar.backoffice.connector.selfcare.dto.SelfcareInstitutionsResponse;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ResourceNotFoundException;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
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
@Slf4j
@Service
public class SelfcareConnectorImpl implements SelfcareConnector {

	private static final String GET_TPP_BY_ENTITY_ID_PATH = "/institutions";


	private final WebClient webClient;

	public SelfcareConnectorImpl(WebClient.Builder webClientBuilder,
		@Value("${rest.client.selfcare.base-url}")
		String baseUrl,
		@Value("${rest.client.selfcare.api-key}")
		String apiKey) {
		this.webClient = webClientBuilder.baseUrl(baseUrl)
			.defaultHeader("Ocp-Apim-Subscription-Key", apiKey).build();
	}

	@Override
	public Mono<Void> getTppOnSelfcareByEntityId(String entityId) {
		if (entityId == null || entityId.isBlank()) {
			return Mono.error(new IllegalArgumentException("entityId must not be blank"));
		}

		return webClient.get().uri(
				uriBuilder -> uriBuilder.path(GET_TPP_BY_ENTITY_ID_PATH).queryParam("taxCode", entityId)
					.build()).retrieve().bodyToMono(SelfcareInstitutionsResponse.class)
			.retryWhen(WebClientRetrySpecs.transientNetwork()).map(
				selfcareResponse -> selfcareResponse.getInstitutions() == null
					? List.<SelfcareInstitution>of() : selfcareResponse.getInstitutions())
			.defaultIfEmpty(List.of())
			.flatMap(institutions -> evaluatePresence(institutions, entityId))
			.onErrorMap(WebClientResponseException.class,
				ex -> new ExternalServiceException("TPP_SERVICE", "getTppOnSelfcare",
					ex.getResponseBodyAsString())).doOnError(
				ex -> log.error("[SELFCARE-CONNECTOR] GET {} failed for entityId={}: {}",
					GET_TPP_BY_ENTITY_ID_PATH, entityId, ex.getMessage()));
	}

	private Mono<Void> evaluatePresence(List<SelfcareInstitution> institutions, String entityId) {
		if (institutions.isEmpty()) {
			return Mono.error(new ResourceNotFoundException("TPP_NOT_ON_SELFCARE", entityId));
		}

		boolean hasActiveOnboarding = institutions.stream().filter(i -> i.getOnboarding() != null)
			.flatMap(i -> i.getOnboarding().stream())
			.anyMatch(o -> "ACTIVE".equalsIgnoreCase(o.getStatus()));

		return hasActiveOnboarding ? Mono.empty()
			: Mono.error(new ResourceNotFoundException("TPP_NOT_ACTIVE_ON_SELFCARE", entityId));
	}
}
