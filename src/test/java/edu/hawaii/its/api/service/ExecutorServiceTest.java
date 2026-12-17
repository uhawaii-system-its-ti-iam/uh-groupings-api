package edu.hawaii.its.api.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.SocketException;
import java.net.SocketTimeoutException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import edu.hawaii.its.api.exception.GrouperException;
import edu.hawaii.its.api.wrapper.MockCommand;
import edu.hawaii.its.api.wrapper.MockResults;
import edu.hawaii.its.api.wrapper.UpdateTimestampCommand;
import edu.hawaii.its.api.wrapper.UpdatedTimestampResults;

class ExecutorServiceTest {

    private final ExecutorService exec = spy(new ExecutorService());
    private final MockCommand command = spy(new MockCommand());

    @BeforeEach
    void skipActualDelays() throws InterruptedException {
        doNothing().when(exec).delay(1000L);
        doNothing().when(exec).delay(2000L);
    }

    @Test
    void wrappedBrokenPipeRecoversOnSecondAttempt() throws InterruptedException {
        command.setRetryOnTransportFailure();
        doThrow(new RuntimeException(new SocketException("Broken pipe")))
                .doReturn(new MockResults("SUCCESS")).when(command).execute();

        assertEquals("SUCCESS", exec.execute(command).getResultCode());

        InOrder order = inOrder(command, exec);
        order.verify(command).execute();
        order.verify(exec).delay(1000L);
        order.verify(command).execute();
        verify(command, times(2)).execute();
    }

    @Test
    void exhaustionStopsAfterThreeAttemptsAndPreservesTheCause() throws InterruptedException {
        command.setRetryOnTransportFailure();
        RuntimeException failure = new RuntimeException(new SocketTimeoutException("Read timed out"));
        doThrow(failure).when(command).execute();

        GrouperException exception = assertThrows(GrouperException.class, () -> exec.execute(command));

        assertSame(failure, exception.getCause());
        InOrder order = inOrder(command, exec);
        order.verify(command).execute();
        order.verify(exec).delay(1000L);
        order.verify(command).execute();
        order.verify(exec).delay(2000L);
        order.verify(command).execute();
        verify(command, times(3)).execute();
    }

    @Test
    void permanentExceptionDoesNotRetry() {
        command.setRetry(true);
        doThrow(new IllegalArgumentException("Invalid request")).when(command).execute();
        assertThrows(GrouperException.class, () -> exec.execute(command));
        verify(command, times(1)).execute();
    }

    @Test
    void retriesAnUnsuccessfulResultUntilSuccess() throws InterruptedException {
        command.setRetry(true);
        doReturn(new MockResults("FAILURE"), new MockResults("SUCCESS")).when(command).execute();

        assertEquals("SUCCESS", exec.execute(command).getResultCode());

        InOrder order = inOrder(command, exec);
        order.verify(command).execute();
        order.verify(exec).delay(1000L);
        order.verify(command).execute();
        verify(command, times(2)).execute();
    }

    @Test
    void returnsTheLastUnsuccessfulResultWhenRetriesAreExhausted() throws InterruptedException {
        command.setRetry(true);
        MockResults lastResult = new MockResults("FAILURE");
        doReturn(new MockResults("FAILURE"), new MockResults("FAILURE"), lastResult).when(command).execute();

        assertSame(lastResult, exec.execute(command));

        InOrder order = inOrder(command, exec);
        order.verify(command).execute();
        order.verify(exec).delay(1000L);
        order.verify(command).execute();
        order.verify(exec).delay(2000L);
        order.verify(command).execute();
        verify(command, times(3)).execute();
    }

    @Test
    void transportOnlyRetryReturnsUnsuccessfulResultImmediately() {
        command.setRetryOnTransportFailure();
        doReturn(new MockResults("FAILURE"), new MockResults("SUCCESS")).when(command).execute();

        assertEquals("FAILURE", exec.execute(command).getResultCode());
        verify(command, times(1)).execute();
    }

    @Test
    void executeOnceReturnsUnsuccessfulResultImmediatelyEvenWhenRetriesAreEnabled() {
        command.setRetry(true);
        doReturn(new MockResults("FAILURE"), new MockResults("SUCCESS")).when(command).execute();

        assertEquals("FAILURE", exec.executeOnce(command).getResultCode());
        verify(command, times(1)).execute();
    }

    @Test
    void resultAndTransportFailuresShareTheSameRetryBudget() {
        command.setRetry(true);
        MockResults lastResult = new MockResults("FAILURE");
        doReturn(new MockResults("FAILURE"))
                .doThrow(new RuntimeException(new SocketException("Broken pipe")))
                .doReturn(lastResult).when(command).execute();

        assertSame(lastResult, exec.execute(command));
        verify(command, times(3)).execute();
    }

    @Test
    void unsafeCommandsAndBatchAttemptsAreSentOnlyOnce() {
        doThrow(new RuntimeException(new SocketException("Broken pipe"))).when(command).execute();
        assertThrows(GrouperException.class, () -> exec.execute(command));

        command.setRetry(true);
        assertThrows(GrouperException.class, () -> exec.executeOnce(command));
        verify(command, times(2)).execute();
    }

    @Test
    void interruptedBackoffStopsRetryingAndRestoresTheInterrupt() throws InterruptedException {
        command.setRetry(true);
        doThrow(new RuntimeException(new SocketException("Broken pipe"))).when(command).execute();
        doThrow(new InterruptedException()).when(exec).delay(1000L);

        try {
            assertThrows(GrouperException.class, () -> exec.execute(command));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        verify(command, times(1)).execute();
    }

    @Test
    void retriesTimestampOptimisticLockConflictWithJitter() throws InterruptedException {
        UpdateTimestampCommand timestamp = mock(UpdateTimestampCommand.class);
        UpdatedTimestampResults result = mock(UpdatedTimestampResults.class);
        when(timestamp.isRetry()).thenReturn(true);
        when(timestamp.isRetryOnFailureResult()).thenReturn(true);
        when(result.getResultCode()).thenReturn("SUCCESS");
        when(timestamp.execute()).thenThrow(new RuntimeException("INVALID_QUERY: StaleObjectStateException"))
                .thenReturn(result);
        doReturn(750L).when(exec).timestampRetryDelayMillis(1);
        doNothing().when(exec).delay(750L);

        assertSame(result, exec.execute(timestamp));

        InOrder order = inOrder(timestamp, exec);
        order.verify(timestamp).execute();
        order.verify(exec).delay(750L);
        order.verify(timestamp).execute();
    }

    @Test
    void timestampRetryDelaysStayWithinTheirBackoffWindows() {
        for (int i = 0; i < 100; i++) {
            long first = exec.timestampRetryDelayMillis(1);
            long second = exec.timestampRetryDelayMillis(2);
            assertTrue(first >= 500 && first < 1000);
            assertTrue(second >= 1000 && second < 1500);
        }
    }
}
