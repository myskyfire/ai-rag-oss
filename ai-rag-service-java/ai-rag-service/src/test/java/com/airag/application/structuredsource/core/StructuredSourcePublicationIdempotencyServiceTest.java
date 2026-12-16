package com.airag.application.structuredsource.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.airag.application.structuredsource.api.StructuredSourcePublishCommand;
import com.airag.infrastructure.repository.StructuredSourcePublicationRepository;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class StructuredSourcePublicationIdempotencyServiceTest {

    @Mock
    private StructuredSourcePublicationRepository publicationRepository;

    @Test
    void shouldProduceSameDigestForEquivalentMapOrdering() {
        StructuredSourcePublicationIdempotencyService service = service();
        StructuredSourcePublishCommand first = command(Map.of("version", "v1", "items", Map.of("name", "demo")));
        Map<String, Object> reordered = new LinkedHashMap<>();
        reordered.put("items", Map.of("name", "demo"));
        reordered.put("version", "v1");
        StructuredSourcePublishCommand second = command(reordered);

        assertEquals(service.digest(first), service.digest(second));
    }

    @Test
    void shouldChangeDigestWhenEffectiveContentChanges() {
        StructuredSourcePublicationIdempotencyService service = service();

        assertNotEquals(service.digest(command(Map.of("version", "v1"))),
                service.digest(command(Map.of("version", "v2"))));
    }

    @Test
    void shouldClaimUsingCanonicalDigestAndCallerScope() {
        StructuredSourcePublishCommand command = command(Map.of("version", "v1"));
        when(publicationRepository.claim(any())).thenReturn(null);

        service().claim(command, "points-prd");

        ArgumentCaptor<StructuredSourcePublicationRepository.ClaimRequest> captor =
                ArgumentCaptor.forClass(StructuredSourcePublicationRepository.ClaimRequest.class);
        verify(publicationRepository).claim(captor.capture());
        StructuredSourcePublicationRepository.ClaimRequest request = captor.getValue();
        assertEquals("upstream-a", request.callerSysId());
        assertEquals(101L, request.kbId());
        assertEquals("points-prd", request.sourceNamespace());
        assertEquals("points:demo", request.sourceRef());
        assertEquals("key-1", request.idempotencyKey());
        assertEquals(service().digest(command), request.requestDigest());
    }

    private StructuredSourcePublicationIdempotencyService service() {
        return new StructuredSourcePublicationIdempotencyService(publicationRepository);
    }

    private StructuredSourcePublishCommand command(Map<String, Object> content) {
        StructuredSourcePublishCommand command = new StructuredSourcePublishCommand();
        command.setSourceSystemId("upstream-a");
        command.setKbId(101L);
        command.setSourceType("prd");
        command.setSourceRef("points:demo");
        command.setTemplateId("points-prd-json");
        command.setTemplateVersion("1");
        command.setInputFormat("application/json");
        command.setIdempotencyKey("key-1");
        command.setContent(content);
        return command;
    }
}
