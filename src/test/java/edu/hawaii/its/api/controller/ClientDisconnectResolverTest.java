package edu.hawaii.its.api.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.SocketException;

import org.apache.catalina.connector.ClientAbortException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import edu.hawaii.its.api.exception.GrouperException;

class ClientDisconnectResolverTest {
    private final ClientDisconnectResolver resolver = new ClientDisconnectResolver();
    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/groupings");
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @Test
    void consumesWrappedServletDisconnectWithoutWritingAResponse() throws Exception {
        var disconnect = new RuntimeException(new ClientAbortException(new IOException("Broken pipe")));

        assertTrue(resolver.resolveException(request, response, null, disconnect).isEmpty());
        assertEquals(0, response.getContentAsByteArray().length);
    }

    @Test
    void leavesOutboundFailuresForControllerAdviceEvenWithIdenticalSocketError() {
        var failure = new GrouperException("GetMembersCommand failed", new SocketException("Broken pipe"));
        response.setCommitted(true);

        assertNull(resolver.resolveException(request, response, null, new RuntimeException(failure)));
    }

    @Test
    void doesNotTreatGeneralIoFailureAsAClientDisconnect() {
        assertNull(resolver.resolveException(request, response, null, new IOException("Disk error")));
    }
}
