package it.gov.pagopa.emd.ar.backoffice.service.tpp;

import static org.assertj.core.api.Assertions.assertThat;

import it.gov.pagopa.emd.ar.backoffice.connector.selfcare.SelfcareConnectorImpl;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.TppNotOnSelfcareException;
import java.net.ConnectException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

public class SelfcareConnectorImplTest {

	private static final String BASE_URL = "http://selfcare.test";
	private static final String API_KEY = "test-api-key";
	private static final String ENTITY_ID = "12345678901";
	private static final String MDC_PRODUCT_ID = "test-product-id";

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
		return new SelfcareConnectorImpl(WebClient.builder().exchangeFunction(exchange),
			BASE_URL, API_KEY, MDC_PRODUCT_ID);
	}

	private static String institutionWithOnboarding(String productId, String status) {
		return "{\"onboarding\":[{\"productId\":\"" + productId + "\",\"status\":\"" + status + "\"}]}";
	}

	// ── MDC onboarding found (→ status) ─────────────────────────────────

	@ParameterizedTest(name = "status {0} is returned as is")
	@ValueSource(strings = {"ACTIVE", "active", "PENDING", "SUSPENDED", "DELETED"})
	void getTppOnSelfcare_MdcOnboarding_ReturnsStatus(String status) {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK,
			"{\"institutions\":[" + institutionWithOnboarding(MDC_PRODUCT_ID, status) + "]}");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.assertNext(response -> assertThat(response.getStatus()).isEqualTo(status))
			.verifyComplete();
	}

	@Test
	void getTppOnSelfcare_MultipleOnboardings_ActiveWins() {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK, """
			{"institutions":[
			  {"onboarding":null},
			  {"onboarding":[{"productId":"test-product-id","status":"PENDING"}]},
			  {"onboarding":[{"productId":"test-other-product","status":"DELETED"}]},
			  {"onboarding":[{"productId":"test-product-id","status":"ACTIVE"}]}
			]}""");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.assertNext(response -> assertThat(response.getStatus()).isEqualTo("ACTIVE"))
			.verifyComplete();
	}

	@Test
	void getTppOnSelfcare_MultipleOnboardingsNoneActive_ReturnsFirstMdcStatus() {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK, """
			{"institutions":[
			  {"onboarding":[{"productId":"test-other-product","status":"ACTIVE"}]},
			  {"onboarding":[{"productId":"test-product-id","status":"PENDING"}]},
			  {"onboarding":[{"productId":"test-product-id","status":"DELETED"}]}
			]}""");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.assertNext(response -> assertThat(response.getStatus()).isEqualTo("PENDING"))
			.verifyComplete();
	}

	@Test
	void getTppOnSelfcare_MissingStatus_ReturnsUnknown() {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK,
			"{\"institutions\":[{\"onboarding\":[{\"productId\":\"test-product-id\"}]}]}");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.assertNext(response -> assertThat(response.getStatus()).isEqualTo("UNKNOWN"))
			.verifyComplete();
	}

	// ── TPP not on Selfcare (→ TppNotOnSelfcareException → 404) ─────────

	@ParameterizedTest(name = "institutions {0} → TppNotOnSelfcareException")
	@ValueSource(strings = {
		"[]",
		"[{\"taxCode\":\"12345678901\"}]",
		"[{\"onboarding\":null}]",
		"[{\"onboarding\":[]}]",
		"[{\"onboarding\":[{\"productId\":\"test-other-product\",\"status\":\"ACTIVE\"}]}]"
	})
	void getTppOnSelfcare_NoMdcOnboarding_ThrowsTppNotOnSelfcare(String institutions) {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK,
			"{\"institutions\":" + institutions + "}");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.expectErrorMatches(ex -> ex instanceof TppNotOnSelfcareException
				&& ex.getMessage().contains(ENTITY_ID))
			.verify();
	}

	// ── Uninterpretable response (→ ExternalServiceException → 5xx) ─────

	@ParameterizedTest(name = "body \"{0}\" → ExternalServiceException")
	@ValueSource(strings = {
		"{}",  // institutions field missing
		""     // empty body
	})
	void getTppOnSelfcare_UninterpretableBody_ThrowsExternalService(String body) {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK, body);

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.expectError(ExternalServiceException.class)
			.verify();
	}

	// ── Upstream errors (→ ExternalServiceException, never "not on Selfcare") ──

	@ParameterizedTest(name = "upstream {0} → ExternalServiceException")
	@ValueSource(ints = {400, 401, 403, 404, 429, 500})
	void getTppOnSelfcare_UpstreamError_MappedToExternalServiceException(int status) {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.valueOf(status),
			"{\"detail\":\"error\"}");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.expectError(ExternalServiceException.class)
			.verify();
	}

	@Test
	void getTppOnSelfcare_UpstreamError_DoesNotLeakUpstreamBody() {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.UNAUTHORIZED,
			"{\"detail\":\"secret-detail\"}");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.expectErrorMatches(ex -> ex instanceof ExternalServiceException
				&& !String.valueOf(ex.getMessage()).contains("secret-detail"))
			.verify();
	}

	// ── Request ─────────────────────────────────────────────────────────

	@Test
	void getTppOnSelfcare_SendsTaxCodeQueryParamAndApiKeyHeader() {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK,
			"{\"institutions\":[" + institutionWithOnboarding(MDC_PRODUCT_ID, "ACTIVE") + "]}");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.expectNextCount(1)
			.verifyComplete();

		ClientRequest request = lastRequest.get();
		assertThat(request.method().name()).isEqualTo("GET");
		assertThat(request.url().getPath()).isEqualTo("/institutions");
		assertThat(request.url().getQuery()).isEqualTo("taxCode=" + ENTITY_ID);
		assertThat(request.headers().getFirst("Ocp-Apim-Subscription-Key")).isEqualTo(API_KEY);
	}

	// ── Failures after retries / decoding (→ ExternalServiceException) ──

	@Test
	void getTppOnSelfcare_MalformedJson_ThrowsExternalService() {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK, "{not json");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.expectError(ExternalServiceException.class)
			.verify(Duration.ofSeconds(10));
	}

	@ParameterizedTest(name = "persistent upstream {0} → ExternalServiceException")
	@ValueSource(ints = {502, 503, 504})
	void getTppOnSelfcare_PersistentGatewayError_ThrowsExternalService(int status) {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.valueOf(status),
			"{\"detail\":\"error\"}");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.expectError(ExternalServiceException.class)
			.verify(Duration.ofSeconds(30));
	}

	@Test
	void getTppOnSelfcare_NetworkFailure_ThrowsExternalService() {
		ExchangeFunction exchange = request -> Mono.error(new WebClientRequestException(
			new ConnectException("connection refused"),
			request.method(), request.url(), request.headers()));
		SelfcareConnectorImpl connector = new SelfcareConnectorImpl(
			WebClient.builder().exchangeFunction(exchange),
			BASE_URL, API_KEY, MDC_PRODUCT_ID);

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(ENTITY_ID))
			.expectError(ExternalServiceException.class)
			.verify(Duration.ofSeconds(30));
	}

	// ── Input validation ────────────────────────────────────────────────

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = {" ", "   "})
	void getTppOnSelfcare_BlankEntityId_ThrowsIllegalArgumentWithoutCallingSelfcare(String entityId) {
		SelfcareConnectorImpl connector = connectorReturning(HttpStatus.OK, "{}");

		StepVerifier.create(connector.getTppOnSelfcareByEntityId(entityId))
			.expectError(IllegalArgumentException.class)
			.verify();

		assertThat(lastRequest.get()).as("Selfcare must not be called").isNull();
	}
}
