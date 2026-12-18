package it.gov.pagopa.emd.ar.backoffice.service.tpp;

import static org.assertj.core.api.Assertions.assertThat;

import it.gov.pagopa.emd.ar.backoffice.connector.selfcare.SelfcareConnectorImpl;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ResourceNotFoundException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

@ExtendWith(MockitoExtension.class)
public class SelfcareConnectorImplTest {

	private static final String BASE_URL = "http://selfcare.test";
	private static final String API_KEY = "test-api-key";
	private static final String ENTITY_ID = "12345678901";

	private final AtomicReference<ClientRequest> lastRequest = new AtomicReference<>();

	private SelfcareConnectorImpl connectorReturning(HttpStatus status, String body) {
		ExchangeFunction exchange = request -> {
			lastRequest.set(request);
			ClientResponse.Builder builder = ClientResponse.create(status)
				.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
			if (body != null && !body.isEmpty()) {
				builder.body(body);
			}
			return Mono.just(builder.build());
		};
		return new SelfcareConnectorImpl(WebClient.builder().exchangeFunction(exchange), BASE_URL, API_KEY);
	}

	// ── TPP not found (→ ResourceNotFoundException → 404) ───────────────

	@Test
	void getTppOnSelfcare_EmptyInstitutionsList_ThrowsResourceNotFound() {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK,
			"{\"institutions\":[]}");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.expectErrorMatches(
				ex -> ex instanceof ResourceNotFoundException && ex.getMessage()
					.contains(ENTITY_ID)).verify();
	}

	@Test
	void getTppOnSelfcare_NullInstitutions_ThrowsResourceNotFound() {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK, "{}");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.expectError(ResourceNotFoundException.class).verify();
	}

	@Test
	void getTppOnSelfcare_EmptyBody_ThrowsResourceNotFound() {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK, "");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.expectError(ResourceNotFoundException.class).verify();
	}

	@Test
	void getTppOnSelfcare_InstitutionWithoutOnboarding_ThrowsResourceNotFound() {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK,
			"{\"institutions\":[{\"taxCode\":\"" + ENTITY_ID + "\"}]}");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.expectErrorMatches(
				ex -> ex instanceof ResourceNotFoundException && ex.getMessage()
					.contains(ENTITY_ID)).verify();
	}

	@Test
	void getTppOnSelfcare_OnboardingNotActive_ThrowsResourceNotFound() {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK,
			"{\"institutions\":[{\"onboarding\":[{\"status\":\"PENDING\"},{\"status\":\"SUSPENDED\"}]}]}");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.expectError(ResourceNotFoundException.class).verify();
	}

	// ── TPP exist ──────────────────────────────────────────────────────

	@Test
	void getTppOnSelfcare_ActiveOnboarding_CompletesEmpty() {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK,
			"{\"institutions\":[{\"onboarding\":[{\"status\":\"ACTIVE\"}]}]}");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.verifyComplete();
	}

	@Test
	void getTppOnSelfcare_ActiveStatusIsCaseInsensitive_CompletesEmpty() {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK,
			"{\"institutions\":[{\"onboarding\":[{\"status\":\"active\"}]}]}");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.verifyComplete();
	}

	@Test
	void getTppOnSelfcare_MultipleInstitutions_OneActive_CompletesEmpty() {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK, """
			{"institutions":[
			  {"onboarding":null},
			  {"onboarding":[{"status":"PENDING"}]},
			  {"onboarding":[{"status":"ACTIVE"}]}
			]}""");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.verifyComplete();
	}

	// ── Request ───────────────────────────────────────────────────────────

	@Test
	void getTppOnSelfcare_SendsTaxCodeQueryParamAndApiKeyHeader() {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK,
			"{\"institutions\":[{\"onboarding\":[{\"status\":\"ACTIVE\"}]}]}");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.verifyComplete();

		ClientRequest request = lastRequest.get();
		assertThat(request.method().name()).isEqualTo("GET");
		assertThat(request.url().getPath()).isEqualTo("/institutions");
		assertThat(request.url().getQuery()).isEqualTo("taxCode=" + ENTITY_ID);
		assertThat(
			request.headers().getFirst("Ocp-Apim-Subscription-Key")).isEqualTo(
			API_KEY);
	}

	// ── Errors ────────────────────────────────────────────────────────────

	@Test
	void getTppOnSelfcare_HttpClientError_MappedToExternalServiceException() {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.BAD_REQUEST,
			"{\"detail\":\"bad request\"}");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.expectError(ExternalServiceException.class).verify();
	}

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = {" ", "   "})
	void getTppOnSelfcare_BlankEntityId_ThrowsIllegalArgumentWithoutCallingSelfcare(
		String entityId) {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK, "{}");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(entityId))
			.expectError(IllegalArgumentException.class).verify();

		assertThat(lastRequest.get()).as("Selfcare must not be called").isNull();
	}
}
