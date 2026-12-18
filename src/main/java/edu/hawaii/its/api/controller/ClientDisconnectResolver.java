package edu.hawaii.its.api.controller;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.catalina.connector.ClientAbortException;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.handler.AbstractHandlerExceptionResolver;
import org.springframework.web.util.DisconnectedClientHelper;

import edu.hawaii.its.api.exception.GrouperException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class ClientDisconnectResolver extends AbstractHandlerExceptionResolver {
    private static final Log logger = LogFactory.getLog(ClientDisconnectResolver.class);

    public ClientDisconnectResolver() {
        setOrder(HIGHEST_PRECEDENCE);
    }

    @Override
    protected ModelAndView doResolveException(HttpServletRequest request, HttpServletResponse response,
            Object handler, Exception exception) {
        var causes = ExceptionUtils.getThrowableList(exception);
        if (causes.stream().anyMatch(GrouperException.class::isInstance)) {
            return null;
        }

        boolean servletFailure = causes.stream().anyMatch(cause -> cause instanceof ClientAbortException
                || cause instanceof AsyncRequestNotUsableException);
        if (servletFailure || (response.isCommitted()
                && DisconnectedClientHelper.isClientDisconnectedException(exception))) {
            logger.warn("Client disconnected during " + request.getMethod() + " " + request.getRequestURI());
            return new ModelAndView();
        }
        return null;
    }
}
