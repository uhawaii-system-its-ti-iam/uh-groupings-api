package edu.hawaii.its.api.exception;

import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.commons.lang3.exception.ExceptionUtils;

public class GrouperException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final AtomicBoolean reported = new AtomicBoolean();

    public boolean markReported() {
        return reported.compareAndSet(false, true);
    }

    public String causeType() {
        Throwable cause = ExceptionUtils.getRootCause(this);
        return cause == null ? getClass().getSimpleName() : cause.getClass().getSimpleName();
    }

    public GrouperException() {
        super("An error occurred upstream from GrouperClient");
    }

    public GrouperException(String message) {
        super(message);
    }

    public GrouperException(Throwable cause) {
        super(cause);
    }

    public GrouperException(String message, Throwable cause) {
        super(message, cause);
    }
}
