package it.gov.pagopa.emd.ar.backoffice.api.v1.message.dto;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * API-layer V1 paginated response for {@code GET /emd/backoffice/api/v1/message-core/search}.
 *
 * <p>Wraps a page of {@link ResponseMessageDTOV1} elements together with
 * standard pagination metadata (page index, page size, total elements and total
 * pages) reflecting the values normalised/capped by the upstream emd-message-core service.</p>
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class MessageSearchResponseDTOV1 {

    /** Current page of Messages. */
    private List<ResponseMessageDTOV1> content;

    /** Cursor to pass in the next request when another page is available. */
    private String nextCursor;

    /** Whether another page is available. */
    private Boolean hasNext;

    /** Effective page size (after default / cap applied upstream). */
    private Integer size;

    /** Total number of Messages satisfying the search criteria. */
    private Long totalElements;

    /** Total number of pages. */
    private Integer totalPages;
}
