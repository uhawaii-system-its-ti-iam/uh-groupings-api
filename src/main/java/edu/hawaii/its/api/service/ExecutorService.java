package edu.hawaii.its.api.service;

import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Service;

import edu.hawaii.its.api.exception.GrouperException;
import edu.hawaii.its.api.wrapper.Command;
import edu.hawaii.its.api.wrapper.GrouperCommand;
import edu.hawaii.its.api.wrapper.Results;
import edu.hawaii.its.api.wrapper.UpdateTimestampCommand;
import edu.internet2.middleware.grouperClient.GrouperClientWsException;
import edu.internet2.middleware.grouperClient.ws.GcWebServiceError;

@Service
public class ExecutorService {
    private static final Log logger = LogFactory.getLog(ExecutorService.class);
    private static final List<Long> RETRY_DELAYS_MILLIS = List.of(1000L, 2000L);
    private static final int TIMESTAMP_RETRY_STEP_MILLIS = 500;

    public <T extends Results> T execute(Command<T> command) {
        if (command instanceof GrouperCommand<?> grouperCommand && grouperCommand.isRetry()) {
            return execute(command, RETRY_DELAYS_MILLIS, grouperCommand.isRetryOnFailureResult());
        }
        return execute(command, List.of(), false);
    }

    // BatchExecutor owns the retry budget for batches.
    <T extends Results> T executeOnce(Command<T> command) {
        return execute(command, List.of(), false);
    }

    private <T extends Results> T execute(Command<T> command, List<Long> delays, boolean retryOnFailureResult) {
        String operation = command.getClass().getSimpleName();
        boolean timestampUpdate = command instanceof UpdateTimestampCommand;
        for (int attempt = 1; ; attempt++) {
            T result = null;
            GrouperException failure = null;
            String retryReason;
            try {
                result = command.execute();
                if (!retryOnFailureResult) {
                    return result;
                }
                String resultCode = result.getResultCode();
                if (resultCode != null && resultCode.startsWith("SUCCESS")) {
                    return result;
                }
                if (attempt > delays.size()) {
                    logger.warn(operation + " failed after " + attempt + " attempt(s) (result code " + resultCode + ")");
                    return result;
                }
                retryReason = "result code " + resultCode;
            } catch (Exception e) {
                failure = new GrouperException(
                        operation + " failed after " + attempt + " attempt(s)", e);
                if (attempt > delays.size() || (!isTransientTransportFailure(e)
                        && !(timestampUpdate && isTimestampLockConflict(e)))) {
                    throw failure;
                }
                retryReason = failure.causeType();
            }

            // Timestamp writes that collided across instances need different retry times.
            long delay = timestampUpdate ? timestampRetryDelayMillis(attempt) : delays.get(attempt - 1);
            logger.warn(operation + " attempt " + attempt + " failed (" + retryReason
                    + "), retrying in " + delay + " ms");
            try {
                delay(delay);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                if (failure != null) {
                    throw failure;
                }
                return result;
            }
        }
    }

    long timestampRetryDelayMillis(int attempt) {
        return (long) TIMESTAMP_RETRY_STEP_MILLIS * attempt
                + ThreadLocalRandom.current().nextInt(TIMESTAMP_RETRY_STEP_MILLIS);
    }

    private static boolean isTimestampLockConflict(Throwable failure) {
        return ExceptionUtils.getThrowableList(failure).stream()
                .map(Throwable::toString)
                .anyMatch(detail -> detail.contains("OptimisticLockException")
                        || detail.contains("StaleObjectStateException"));
    }

    static boolean isTransientTransportFailure(Throwable failure) {
        List<Throwable> causes = ExceptionUtils.getThrowableList(failure);
        if (causes.stream().anyMatch(cause -> cause instanceof GcWebServiceError
                || cause instanceof GrouperClientWsException)) {
            return false;
        }
        return causes.stream().anyMatch(ExecutorService::isTransportCause);
    }

    private static boolean isTransportCause(Throwable cause) {
        if (cause instanceof ConnectException || cause instanceof SocketTimeoutException
                || cause instanceof EOFException || cause instanceof NoRouteToHostException) {
            return true;
        }
        // The HTTP client also exposes timeouts and a missing response as specific IOException subclasses.
        if (!(cause instanceof IOException)) {
            return false;
        }
        String type = cause.getClass().getSimpleName();
        String message = String.valueOf(cause.getMessage()).toLowerCase(Locale.ROOT);
        return type.equals("ConnectTimeoutException") || type.equals("NoHttpResponseException")
                || type.equals("ConnectionClosedException") || type.equals("TruncatedChunkException")
                || message.contains("broken pipe") || message.contains("connection reset")
                || message.contains("connection aborted") || message.contains("network is unreachable");
    }

    protected void delay(long millis) throws InterruptedException {
        Thread.sleep(millis);
    }
}
