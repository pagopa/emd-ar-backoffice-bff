package it.gov.pagopa.emd.ar.backoffice.connector.message;

import java.net.URI;
import java.util.HashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.util.UriBuilder;

import it.gov.pagopa.emd.ar.backoffice.api.v1.message.dto.MessageSearchResponseDTOV1;
import it.gov.pagopa.emd.ar.backoffice.config.WebClientRetrySpecs;
import it.gov.pagopa.emd.ar.backoffice.api.v1.message.dto.MessageDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.message.dto.SendResponseDTOV1;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.InvalidSearchFieldException;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ResourceNotFoundException;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.TooManyRequestsException;
import jakarta.validation.ValidationException;
import lombok.extern.slf4j.Slf4j;
import it.gov.pagopa.emd.ar.backoffice.api.v1.message.dto.ResponseMessageDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.message.dto.MessageSearchParameterV1;
import reactor.core.Exceptions;
import reactor.core.publisher.Mono;

@Slf4j
@Service
public class MessageCoreConnectorImpl implements MessageCoreConnector {
    
    private static final String SEARCH_MESSAGE_PATH     = "/emd/message-core/search";
    private static final String MESSAGE_BY_ID_PATH      = "/emd/message-core/{entityId}/{messageId}";
    private static final String SEND_MESSAGE_PATH       = "/emd/message-core/sendMessage";

    private static final ParameterizedTypeReference<Map<String, Object>> UPSTREAM_ERROR_TYPE =
            new ParameterizedTypeReference<>() { };

    private final WebClient webClient;

    public MessageCoreConnectorImpl(WebClient.Builder webClientBuilder,
            @Value ("${rest.client.message.base-url}") String baseUrl) {
        this.webClient = webClientBuilder.baseUrl(baseUrl).build();
    }

    /**
     * {@inheritDoc}
     *
     * <p>Sends a {@code GET /emd/message-core/search} to the remote emd-message service, adding only
     * non-null / non-blank query parameters to the URI. The {@code fields} list, when
     * non-empty, is added as multiple {@code fields=X} query parameters. The full paginated
     * {@link MessageSearchResponseDTOV1} is returned on success.</p>
     *
     * <p>HTTP 400 with body {@code INVALID_SEARCH_FIELD} is mapped to
     * {@link InvalidSearchFieldException}; all other errors become
     * {@link ExternalServiceException}.</p>
     *
     * <p>GET is idempotent, so transient retries are safe via
     * {@link WebClientRetrySpecs#transientNetwork()}.</p>
     */
    @Override
    public Mono<MessageSearchResponseDTOV1> searchMessages(MessageSearchParameterV1 request) {
        
        String joinedFields = request.getFields() != null ? String.join(",", request.getFields()) : "";
                
        return webClient.get()
                .uri(uriBuilder -> buildSearchUri(uriBuilder, request))
                .retrieve()
                .onStatus(status -> status.value() == 400, response ->
                        response.bodyToMono(String.class)
                                .defaultIfEmpty("400 Bad Request (No body)")
                                .flatMap(body -> {
                                    if (body.contains("INVALID_SEARCH_FIELD")) {
                                        return Mono.error(new InvalidSearchFieldException(joinedFields, body));
                                    }
                                    return Mono.error(new ExternalServiceException("MESSAGE_SERVICE", "searchMessages", body));
                                })
                )
                .onStatus(status -> status.value() == 429, response ->
                    response.bodyToMono(String.class)
                            .flatMap(body -> Mono.error(new TooManyRequestsException(body))))
                .bodyToMono(MessageSearchResponseDTOV1.class)
                .retryWhen(WebClientRetrySpecs.transientNetwork())
                .onErrorMap(Throwable.class, ex -> {
                    if (ex instanceof InvalidSearchFieldException || ex instanceof ExternalServiceException|| ex instanceof TooManyRequestsException) {
                        return ex;
                    }
                    if (ex instanceof WebClientResponseException wce) {
                        String errorBody = wce.getResponseBodyAsString();
                        return new ExternalServiceException("MESSAGE_SERVICE", "searchMessages",
                                errorBody.isBlank() ? wce.getStatusCode().toString() : errorBody);
                    }
                    return new ExternalServiceException("MESSAGE_SERVICE", "searchMessages", ex.getMessage());
                })
                .doOnError(ex -> log.error(
                        "[MESSAGE-CONNECTOR] GET {} failed (messageId={}, recipientId={}, originId={}, cursor={}, fields={}): {}",
                        SEARCH_MESSAGE_PATH,
                        request.getMessageId() != null ? "***" : null,
                        request.getRecipientId() != null ? "***" : null,
                        request.getOriginId() != null ? "***" : null,
                        request.getCursor() != null ? "***" : null,
                        request.getFields() != null ? request.getFields().size() : 0,
                        ex.getMessage()));
    }

    /**
     * Builds the URI for {@code GET /emd/message-core/search}, appending only the query parameters
     * that are actually provided (non-null / non-blank). Extracted to keep the cognitive
     * complexity of {@link #searchMessages} within the allowed threshold.
     *
     * <p>Free-text values ({@code messageId}, {@code recipientId}, {@code originId}, {@code cursor})
     * are bound as URI variables instead of literal template text. With the WebClient default
     * {@code EncodingMode.TEMPLATE_AND_VALUES}, URI variables are strictly encoded (every reserved
     * character, including {@code +}), while literals would leave {@code +} unencoded (decoded as a
     * space upstream) and treat {@code {...}} as template placeholders (expansion failure).</p>
     */
    private URI buildSearchUri(UriBuilder uriBuilder, MessageSearchParameterV1 request) {
        
        Map<String, Object> uriVariables = new HashMap<>();
        uriBuilder.path(SEARCH_MESSAGE_PATH);
        
        addEncodedQueryParam(uriBuilder, uriVariables, "messageId", request.getMessageId());
        addEncodedQueryParam(uriBuilder, uriVariables, "recipientId", request.getRecipientId());
        addEncodedQueryParam(uriBuilder, uriVariables, "originId", request.getOriginId());
        if (request.getState() != null) {
            uriBuilder.queryParam("state", request.getState());
        }
        if (request.getStartDate() != null) {
            uriBuilder.queryParam("startDate", request.getStartDate());
        }
        if (request.getEndDate() != null) {
            uriBuilder.queryParam("endDate", request.getEndDate());
        }
        addEncodedQueryParam(uriBuilder, uriVariables, "cursor", request.getCursor());
        if (request.getSize() != null) {
            uriBuilder.queryParam("size", request.getSize());
        }
        if (request.getFields() != null && !request.getFields().isEmpty()) {
            request.getFields().forEach(f -> uriBuilder.queryParam("fields", f));
        }

        return uriBuilder.build(uriVariables);
    }

    /**
     * Adds {@code name={name}} to the query string and binds {@code value} as the URI variable,
     * so that it is strictly encoded at build time. Blank values are skipped.
     */
    private static void addEncodedQueryParam(UriBuilder uriBuilder, Map<String, Object> uriVariables,
            String name, String value) {
        if (StringUtils.hasText(value)) {
            uriBuilder.queryParam(name, "{" + name + "}");
            uriVariables.put(name, value);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>Sends a {@code GET /emd/message-core/{entityId}/{messageId}} to the remote emd-message-core service.
     * A 404 response is converted to a {@link ResourceNotFoundException} so the BFF
     * can propagate a clean HTTP 404 to the caller. All other errors are wrapped in
     * {@link ExternalServiceException}.</p>
     *
     * <p>Safe to retry with {@link WebClientRetrySpecs#transientNetwork()} — GET is idempotent.</p>
     */
    @Override
    public Mono<ResponseMessageDTOV1> getMessageByEntityIdAndMessageId(String entityId, String messageId) {
        return webClient.get()
                .uri(MESSAGE_BY_ID_PATH, entityId, messageId)
                .retrieve()
                .onStatus(status -> status.value() == 404, response ->
                        response.bodyToMono(String.class)
                                .defaultIfEmpty("")
                                .flatMap(body -> {
                                String errorMessage = String.format("id %s for entity %s", messageId, entityId);
                                return Mono.error(new ResourceNotFoundException("MESSAGE", errorMessage));
                            }))
                .bodyToMono(ResponseMessageDTOV1.class)
                .retryWhen(WebClientRetrySpecs.transientNetwork())
                .onErrorMap(Throwable.class, ex -> {
                    if (ex instanceof ResourceNotFoundException || ex instanceof ExternalServiceException) {
                        return ex;
                    }
                    
                    Throwable cause = Exceptions.unwrap(ex);

                    if (cause instanceof WebClientResponseException responseException) {
                        return new ExternalServiceException("MESSAGE_SERVICE", "getMessageByEntityIdAndMessageId", responseException.getResponseBodyAsString());
                    }

                    return new ExternalServiceException("MESSAGE_SERVICE", "getMessageByEntityIdAndMessageId", cause.getMessage());
                })
                .doOnError(ex -> log.error(
                    "[MESSAGE-CONNECTOR] GET {} failed for entityId={} and messageId={}: {}",
                    MESSAGE_BY_ID_PATH, entityId, messageId, ex.getMessage()));
    }

    /**
     * {@inheritDoc}
     *
     * <p>Sends a {@code DELETE /emd/message-core/{entityId}/{messageId}} to the remote emd-message-core service.
     * A 404 response is converted to a {@link ResourceNotFoundException}.
     * All other errors are wrapped in {@link ExternalServiceException}.</p>
     *
     * <p>Safe to retry with {@link WebClientRetrySpecs#transientNetwork()} — DELETE is idempotent in this context.</p>
     */
    @Override
    public Mono<Void> deleteMessageByEntityIdAndMessageId(String entityId, String messageId) {
        return webClient.delete()
                .uri(MESSAGE_BY_ID_PATH, entityId, messageId)

                .retrieve()
                .onStatus(status -> status.value() == 404, response ->
                        response.bodyToMono(String.class)
                                .defaultIfEmpty("")
                                .flatMap(body -> {
                                    String errorMessage = String.format("id %s for entity %s", messageId, entityId);
                                    return Mono.error(new ResourceNotFoundException("MESSAGE", errorMessage));
                                }))
                .bodyToMono(Void.class)
                .retryWhen(WebClientRetrySpecs.transientNetwork())
                .onErrorMap(Throwable.class, ex -> {
                    if (ex instanceof ResourceNotFoundException || ex instanceof ExternalServiceException) {
                        return ex;
                    }
                    
                    Throwable cause = Exceptions.unwrap(ex);

                    if (cause instanceof WebClientResponseException wce) {
                        return new ExternalServiceException(
                                "MESSAGE_SERVICE", "deleteMessageByEntityIdAndMessageId", 
                                wce.getResponseBodyAsString().isBlank() ? wce.getStatusCode().toString() : wce.getResponseBodyAsString()
                        );
                    }
                    
                    return new ExternalServiceException("MESSAGE_SERVICE", "deleteMessageByEntityIdAndMessageId", cause.getMessage());
                })
                .doOnError(ex -> log.error(
                    "[MESSAGE-CONNECTOR] DELETE {} failed for entityId={} and messageId={}: {}",
                    MESSAGE_BY_ID_PATH, entityId, messageId, ex.getMessage()));
    }

    /**
     * {@inheritDoc}
     *
     * <p>Sends a {@code POST /emd/message-core/sendMessage} to the remote emd-message-core service.
     * HTTP 200 ({@code OK}) and HTTP 202 ({@code NO_CHANNELS_ENABLED}) are both successful outcomes.</p>
     *
     * <p>HTTP 400 is mapped to {@link ValidationException} carrying the upstream validation
     * message, HTTP 429 to {@link TooManyRequestsException}, everything else to
     * {@link ExternalServiceException}.</p>
     *
     * <p>POST is not idempotent (the message would be enqueued twice), so only
     * {@link WebClientRetrySpecs#connectFailureOnly()} is applied.</p>
     */
    @Override
    public Mono<SendResponseDTOV1> sendMessage(MessageDTOV1 messageDTO) {
        return webClient.post()
                .uri(SEND_MESSAGE_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(messageDTO)
                .retrieve()
                .onStatus(status -> status.value() == 400, response ->
                        response.bodyToMono(UPSTREAM_ERROR_TYPE)
                                .map(body -> String.valueOf(body.getOrDefault("message", "Invalid request")))
                                .onErrorResume(ex -> Mono.just("Invalid request"))
                                .defaultIfEmpty("Invalid request")
                                .flatMap(message -> Mono.error(new ValidationException(
                                        "Message core rejected the message: " + message))))
                .onStatus(status -> status.value() == 429, response ->
                        response.bodyToMono(String.class)
                                .defaultIfEmpty("429 Too Many Requests")
                                .flatMap(body -> Mono.error(new TooManyRequestsException(body))))
                .bodyToMono(SendResponseDTOV1.class)
                .retryWhen(WebClientRetrySpecs.connectFailureOnly())
                .onErrorMap(Throwable.class, ex -> {
                    if (ex instanceof ValidationException || ex instanceof TooManyRequestsException
                            || ex instanceof ExternalServiceException) {
                        return ex;
                    }

                    Throwable cause = Exceptions.unwrap(ex);

                    if (cause instanceof WebClientResponseException wce) {
                        String errorBody = wce.getResponseBodyAsString();
                        return new ExternalServiceException("MESSAGE_SERVICE", "sendMessage",
                                errorBody.isBlank() ? wce.getStatusCode().toString() : errorBody);
                    }

                    return new ExternalServiceException("MESSAGE_SERVICE", "sendMessage", cause.getMessage());
                })
                .doOnError(ex -> log.error(
                    "[MESSAGE-CONNECTOR] POST {} failed for messageId={}: {}",
                    SEND_MESSAGE_PATH, messageDTO.getMessageId(), ex.getMessage()));
    }

}
