package edu.hawaii.its.api.service;

import java.util.concurrent.ThreadLocalRandom;

import org.springframework.stereotype.Service;

import edu.hawaii.its.api.wrapper.GrouperCommand;
import edu.hawaii.its.api.wrapper.Command;
import edu.hawaii.its.api.wrapper.Results;

import edu.internet2.middleware.grouperClientExt.org.apache.commons.logging.Log;
import edu.internet2.middleware.grouperClientExt.org.apache.commons.logging.LogFactory;

import edu.hawaii.its.api.exception.GrouperException;

@Service
public class ExecutorService {
    protected final Log logger = LogFactory.getLog(getClass());

    private static final int MAX_RETRIES = 2;
    private static final int DELAY = 500;
    private static final int MAX_JITTER = 500;

    public <T extends Results> T execute(Command<T> command) {

        boolean retry = false;

        if (command instanceof GrouperCommand) {
            retry = ((GrouperCommand<?>) command).isRetry();
        }

        String text = "execute; " + command.getClass().getSimpleName() + ": ";
        T result = null;
        Exception ex = null;
        String failure = null;
        boolean interrupted = false;
        int attempts = 0;
        boolean tryAgain = true;

        while (tryAgain) {
            ex = null;
            try {
                result = command.execute();
                if (result.getResultCode().startsWith("SUCCESS")) {
                    logger.debug(text + "execution success");
                    return result;
                }
                failure = "resultCode: " + result.getResultCode();
            } catch (Exception e) {
                ex = e;
                failure = e.toString();
            }
            attempts++;

            tryAgain = retry && attempts <= MAX_RETRIES;
            if (tryAgain) {
                // A failure that a retry may still fix is a warning; only the final failure is an error.
                long wait = retryDelayMillis(attempts - 1);
                logger.warn(text + "Execution failed (" + failure + "), retrying in " + wait + " ms (attempt "
                        + (attempts + 1) + " of " + (MAX_RETRIES + 1) + ")");
                delay(wait);
                // An interrupted thread would retry without waiting; stop instead.
                interrupted = Thread.currentThread().isInterrupted();
                tryAgain = !interrupted;
            }
        }

        String attemptsText = retry
                ? " after " + attempts + " attempt(s)" + (interrupted ? ", interrupted while waiting to retry" : "")
                : "";
        if (ex != null) {
            logger.error(text + "Execution failed" + attemptsText + ": " + failure);
            throw new GrouperException("GrouperClient execution failed: " + command.getClass().getSimpleName(), ex);
        }
        if (retry) {
            logger.warn(text + "Execution failed" + attemptsText + " (" + failure + ")");
        }
        return result;
    }

    /**
     * The wait before retrying after failed attempt i (0-based): DELAY * (i + 1) plus up to MAX_JITTER of random
     * jitter. The jitter spreads out the retries of requests that failed together, such as concurrent updates of
     * the same group's timestamp, so they don't collide again.
     */
    protected long retryDelayMillis(int i) {
        // Not security-sensitive: only spreads out retries.
        return (long) DELAY * (i + 1) + ThreadLocalRandom.current().nextInt(MAX_JITTER);
    }

    protected void delay(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ie) {
            // Keep the interrupt for the caller; execute() logs that it stopped retrying.
            Thread.currentThread().interrupt();
        }
    }
}
