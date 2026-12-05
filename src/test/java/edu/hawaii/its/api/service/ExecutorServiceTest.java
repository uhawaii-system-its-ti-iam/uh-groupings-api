package edu.hawaii.its.api.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;

import java.util.HashSet;
import java.util.Set;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import edu.hawaii.its.api.configuration.SpringBootWebApplication;
import edu.hawaii.its.api.exception.GrouperException;
import edu.hawaii.its.api.wrapper.Command;
import edu.hawaii.its.api.wrapper.MockCommand;
import edu.hawaii.its.api.wrapper.MockResults;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("localTest")
@SpringBootTest(classes = { SpringBootWebApplication.class })
public class ExecutorServiceTest {

    private MockCommand mockCommand;

    @Autowired
    private ExecutorService exec;

    @BeforeEach
    public void setUp() {
        mockCommand = spy(new MockCommand());
    }

    @Test
    public void successfulExecutionWithRetry() {
        mockCommand.setRetry(true);

        doReturn(new MockResults("SUCCESS")).when(mockCommand).execute();
        assertSuccessfulExecution(mockCommand);

        doThrow(new RuntimeException()).when(mockCommand).execute();
        doReturn(new MockResults("SUCCESS")).when(mockCommand).execute();
        assertSuccessfulExecution(mockCommand);

        doReturn(new MockResults("FAILURE")).when(mockCommand).execute();
        doReturn(new MockResults("SUCCESS")).when(mockCommand).execute();
        assertSuccessfulExecution(mockCommand);

        doThrow(new RuntimeException()).when(mockCommand).execute();
        doThrow(new RuntimeException()).when(mockCommand).execute();
        doReturn(new MockResults("SUCCESS")).when(mockCommand).execute();
        assertSuccessfulExecution(mockCommand);
    }

    @Test
    public void successfulExecutionWithoutRetry() {
        mockCommand.setRetry(false);

        doReturn(new MockResults("SUCCESS")).when(mockCommand).execute();
        assertSuccessfulExecution(mockCommand);
    }

    @Test
    public void unsuccessfulExecutionWithRetry() {
        mockCommand.setRetry(true);

        when(mockCommand.execute())
                .thenThrow(new RuntimeException("first attempt failed"))
                .thenReturn(new MockResults("FAILURE"))
                .thenThrow(new RuntimeException("third attempt failed"));

        assertThrows(GrouperException.class, () -> exec.execute(mockCommand));

        reset(mockCommand);
        mockCommand.setRetry(true);
        when(mockCommand.execute())
                .thenReturn(new MockResults("FAILURE"))
                .thenReturn(new MockResults("FAILURE"))
                .thenReturn(new MockResults("FAILURE"));

        assertUnsuccessfulExecution(mockCommand);
    }

    @Test
    public void unsuccessfulExecutionWithoutRetry() {
        mockCommand.setRetry(false);

        doThrow(new RuntimeException()).when(mockCommand).execute();
        assertThrows(GrouperException.class, () -> exec.execute(mockCommand));

        doReturn(new MockResults("FAILURE")).when(mockCommand).execute();
        assertUnsuccessfulExecution(mockCommand);
    }

    @Test
    public void retriesUntilSuccess() {
        mockCommand.setRetry(true);
        when(mockCommand.execute())
                .thenThrow(new RuntimeException("first attempt failed"))
                .thenReturn(new MockResults("SUCCESS"));
        assertSuccessfulExecution(mockCommand);
        verify(mockCommand, times(2)).execute();

        reset(mockCommand);
        mockCommand.setRetry(true);
        when(mockCommand.execute())
                .thenReturn(new MockResults("FAILURE"))
                .thenThrow(new RuntimeException("second attempt failed"))
                .thenReturn(new MockResults("SUCCESS"));
        assertSuccessfulExecution(mockCommand);
        verify(mockCommand, times(3)).execute();
    }

    @Test
    public void stopsRetryingWhenInterrupted() {
        mockCommand.setRetry(true);
        when(mockCommand.execute()).thenReturn(new MockResults("FAILURE"));
        Thread.currentThread().interrupt();
        try {
            assertUnsuccessfulExecution(mockCommand);
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        verify(mockCommand, times(1)).execute();

        reset(mockCommand);
        mockCommand.setRetry(true);
        when(mockCommand.execute()).thenThrow(new RuntimeException("first attempt failed"));
        Thread.currentThread().interrupt();
        try {
            assertThrows(GrouperException.class, () -> exec.execute(mockCommand));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        verify(mockCommand, times(1)).execute();
    }

    @Test
    public void catchInterruptedException() {
        Thread.currentThread().interrupt();
        exec.delay(1000);
        // The interrupt is kept for the caller (Thread.interrupted() also clears it).
        assertTrue(Thread.interrupted());
    }

    @Test
    public void retryDelayMillis() {
        // Every retry waits, the first one included, and the waits grow with the attempt number.
        for (int n = 0; n < 100; n++) {
            long firstWait = exec.retryDelayMillis(0);
            assertTrue(firstWait >= 500 && firstWait < 1000, "first retry wait: " + firstWait);
            long secondWait = exec.retryDelayMillis(1);
            assertTrue(secondWait >= 1000 && secondWait < 1500, "second retry wait: " + secondWait);
        }
    }

    @Test
    public void retryDelayMillisHasJitter() {
        // Requests that failed together don't all retry after the same wait.
        Set<Long> waits = new HashSet<>();
        for (int n = 0; n < 100; n++) {
            waits.add(exec.retryDelayMillis(0));
        }
        assertTrue(waits.size() > 1);
    }

    private void assertSuccessfulExecution(MockCommand command) {
        MockResults result = exec.execute(command);
        assertNotNull(result);
        assertEquals("SUCCESS", result.getResultCode());
    }

    private void assertUnsuccessfulExecution(Command<MockResults> command) {
        MockResults result = exec.execute(command);
        assertNotNull(result);
        assertNotEquals("SUCCESS", result.getResultCode());
    }
}
