package edu.hawaii.its.api.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.time.Instant;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import edu.hawaii.its.api.exception.GrouperException;

class GrouperDigestTest {
    private static final Instant START = Instant.parse("2026-12-03T23:00:00Z");

    private final JavaMailSender mail = mock(JavaMailSender.class);
    private Instant now = START;

    private final EmailService email = new EmailService(mail, null) {
        @Override
        Instant currentTime() {
            return now;
        }
    };

    @Test
    void groupsFiveFailuresAndIncludesOnlyTheFirstTrace() {
        email.setEnabled(true);
        GrouperException first = refused();

        email.reportGrouperFailure("/owners/duplicates", first);
        email.reportGrouperFailure("/jobs/123", first);
        email.reportGrouperFailure("/owners/duplicates", refused());
        email.reportGrouperFailure("/members", refused());
        email.reportGrouperFailure("/owners", refused());
        email.reportGrouperFailure("/include", new GrouperException("SubjectsCommand failed after 3 attempt(s)",
                new SocketTimeoutException("second error detail")));

        now = START.plusSeconds(59);
        email.sendDueGrouperDigests();
        verifyNoInteractions(mail);

        now = START.plusSeconds(60);
        email.sendDueGrouperDigests();
        email.sendDueGrouperDigests();

        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(sent.capture());
        String body = sent.getValue().getText();
        assertTrue(body.contains("Cause of Response:"));
        assertTrue(body.contains("Exception Thrown:"));
        assertTrue(body.contains("Host Name:"));
        assertTrue(body.contains("Total Failures: 5"));
        assertTrue(body.contains("Endpoint: /owners/duplicates\n"
                + "Failure: GetMembersCommand failed after 3 attempt(s) (ConnectException)\nOccurrences: 2"));
        assertTrue(body.contains("Endpoint: /include"));
        assertTrue(body.contains("SocketTimeoutException"));
        assertFalse(body.contains("/jobs/123"));

        String trace = body.substring(body.indexOf("Representative API Stack Trace:"));
        assertTrue(trace.contains("Caused by: java.net.ConnectException"));
        assertFalse(trace.contains("SocketTimeoutException"));
        assertFalse(trace.contains("private request data"));
    }

    @Test
    void startsANewWindowEvenIfThePreviousEmailHasNotBeenSent() {
        email.setEnabled(true);
        email.reportGrouperFailure("/first", refused());

        now = START.plusSeconds(60);
        email.reportGrouperFailure("/next", refused());
        email.sendDueGrouperDigests();
        verify(mail).send(any(SimpleMailMessage.class));

        now = START.plusSeconds(120);
        email.sendDueGrouperDigests();

        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail, times(2)).send(sent.capture());
        assertTrue(sent.getAllValues().get(0).getText().contains("Endpoint: /first"));
        assertFalse(sent.getAllValues().get(0).getText().contains("Endpoint: /next"));
        assertTrue(sent.getAllValues().get(1).getText().contains("Endpoint: /next"));
    }

    @Test
    void limitsTheRepresentativeTrace() {
        email.setEnabled(true);
        GrouperException failure = refused();
        StackTraceElement[] frames = new StackTraceElement[1000];
        Arrays.fill(frames, new StackTraceElement("edu.hawaii.its.api.TestCommand", "execute", "TestCommand.java", 42));
        failure.setStackTrace(frames);
        email.reportGrouperFailure("/members", failure);

        now = START.plusSeconds(60);
        email.sendDueGrouperDigests();

        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(sent.capture());
        String body = sent.getValue().getText();
        String trace = body.substring(body.indexOf("Representative API Stack Trace:"));
        assertTrue(trace.contains("980 frames omitted"));
        assertTrue(trace.contains("Caused by: java.net.ConnectException"));
        assertTrue(trace.length() < 8100);
    }

    @Test
    void disabledEmailDoesNotQueueADigest() {
        email.reportGrouperFailure("/members", refused());
        email.setEnabled(true);
        now = START.plusSeconds(60);
        email.sendDueGrouperDigests();
        verifyNoInteractions(mail);
    }

    private static GrouperException refused() {
        return new GrouperException("GetMembersCommand failed after 3 attempt(s)",
                new ConnectException("private request data"));
    }
}
