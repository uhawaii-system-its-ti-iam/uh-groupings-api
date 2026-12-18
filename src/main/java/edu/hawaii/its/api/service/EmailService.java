package edu.hawaii.its.api.service;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import edu.hawaii.its.api.exception.AccessDeniedException;
import edu.hawaii.its.api.exception.GrouperException;
import edu.hawaii.its.api.type.EmailResult;
import edu.hawaii.its.api.type.Feedback;
import edu.hawaii.its.api.type.RetireGroupingResult;

@Service
public class EmailService {

    @Value("${email.send.recipient}")
    private String recipient;

    @Value("${email.send.from}")
    private String from;

    @Value("${email.is.enabled}")
    private boolean isEnabled;

    @Value("${email.send.default-recipient}")
    private String defaultRecipient;

    @Value("${email.retirement.iam-team-recipient}")
    private String iamTeamRecipient;

    @Value("${app.environment}")
    private String environment;

    private static final Log logger = LogFactory.getLog(EmailService.class);

    private final JavaMailSender javaMailSender;

    private final SubjectService subjectService;

    private static final Duration GROUPER_DIGEST_WINDOW = Duration.ofSeconds(60);
    private static final int MAX_TRACE_LENGTH = 8000;
    private static final int MAX_FRAMES_PER_CAUSE = 20;
    private final Deque<GrouperDigest> grouperDigests = new ArrayDeque<>();

    public EmailService(JavaMailSender javaMailSender, SubjectService subjectService) {
        this.javaMailSender = javaMailSender;
        this.subjectService = subjectService;
    }

    public EmailResult sendFeedback(String currentUser, Feedback feedback) {
        logger.info("Feedback received in EmailService: " + feedback);

        if (!subjectService.isValidIdentifier(currentUser, currentUser)) {
            throw new AccessDeniedException();
        }

        if (!isEnabled) {
            logger.warn("Email service is not enabled. Set email.is.enabled property to true to enable");
            return new EmailResult();
        }

        String hostname = "Unknown Host";

        try {
            InetAddress ip = this.getLocalHost();
            hostname = ip.getHostName();
        } catch (UnknownHostException f) {
            logger.error("Error", f);
        }

        SimpleMailMessage msg = new SimpleMailMessage();
        msg.setTo(recipient);
        msg.setFrom(from);
        String text = "";
        String header = "UH Groupings service feedback [" + feedback.getType() + "]";
        text += "Host Name: " + hostname + ".\n";
        if (!recipient.equals(defaultRecipient)) {
            text += "Recipient overridden to: " + recipient + "\n";
        }
        text += "----------------------------------------------------" + "\n\n";
        text += "Submitted name: " + feedback.getName() + "\n\n";
        text += "Submitted email: <" + feedback.getEmail() + ">\n\n";
        text += "Feedback type: " + feedback.getType() + "\n\n";
        text += "--------------------------" + "\n\n";
        text += "Feedback: " + feedback.getMessage() + "\n\n";
        if (!feedback.getExceptionMessage().isEmpty()) {
            text += "Stack Trace: " + feedback.getExceptionMessage();
        }
        msg.setText(text);
        msg.setSubject(header);
        try {
            javaMailSender.send(msg);
        } catch (MailException ex) {
            logger.error("Error", ex);
        }
        return new EmailResult(msg);
    }

    public EmailResult sendStackTrace(String currentUser, String stackTrace) {
        logger.info("Feedback Error email has been triggered.");

        if (!subjectService.isValidIdentifier(currentUser, currentUser)) {
            throw new AccessDeniedException();
        }

        if (!isEnabled) {
            logger.warn("Email service is not enabled. Set email.is.enabled property to true");
            return new EmailResult();
        }

        String hostname = "Unknown Host";
        try {
            InetAddress ip = this.getLocalHost();
            hostname = ip.getHostName();
        } catch (UnknownHostException f) {
            logger.error("Error", f);
        }

        SimpleMailMessage msg = new SimpleMailMessage();
        msg.setTo(recipient);
        msg.setFrom(from);
        String text = "";
        String header =  "(" + environment + ") UH Groupings UI Error Response";
        text += "Cause of Response: The UI threw an exception while making a request to the API. \n\n";
        text += "Host Name: " + hostname + ".\n";
        if (!recipient.equals(defaultRecipient)) {
            text += "Recipient overridden to: " + recipient + "\n";
        }
        text += "----------------------------------------------------" + "\n\n";
        text += "UI Stack Trace: \n\n" + stackTrace;
        msg.setText(text);
        msg.setSubject(header);
        try {
            javaMailSender.send(msg);
        } catch (MailException ex) {
            logger.error("Error", ex);
        }
        return new EmailResult(msg);
    }

    public void sendWithStack(Exception e, String exceptionType, String path) {
        logger.info("Feedback Error email has been triggered.");
        if (!isEnabled) {
            logger.warn("Email service is not enabled. Set email.is.enabled property to true");
            return;
        }

        InetAddress ip;
        String hostname = "Unknown Host";

        StringWriter sw = new StringWriter();
        e.printStackTrace(new PrintWriter(sw));
        String exceptionAsString = sw.toString();

        try {
            ip = this.getLocalHost();
            hostname = ip.getHostName();
        } catch (UnknownHostException f) {
            logger.error("Error", f);
        }

        SimpleMailMessage msg = new SimpleMailMessage();
        msg.setTo(recipient);
        msg.setFrom(from);
        String text = "";
        String header =  "(" + environment + ") UH Groupings API Error Response";
        text += "Cause of Response: The API threw an exception that has triggered the ErrorControllerAdvice. \n\n";
        text += "Exception Thrown: ErrorControllerAdvice threw the " + exceptionType + ".\n\n";
        text += "Host Name: " + hostname + ".\n";
        text += "Endpoint Path: " + path + "\n";
        if (!recipient.equals(defaultRecipient)) {
            text += "Recipient overridden to: " + recipient + "\n";
        }
        text += "----------------------------------------------------" + "\n\n";
        text += "API Stack Trace: \n\n" + exceptionAsString;
        msg.setText(text);
        msg.setSubject(header);
        try {
            javaMailSender.send(msg);
        } catch (MailException ex) {
            logger.error("Error", ex);
        }
    }

    public RetireGroupingResult sendRetireGroupingEmails(String groupingPath, String requestorEmail,
            String groupingName, String description, List<String> ownerEmails, String requestorName) {
        logger.info("Starting retire grouping email notifications for: " + groupingPath);

        if (!isEnabled) {
            logger.warn("Email service is not enabled. Skipping email notifications.");
            return retirementResult(false, "Email service is not enabled.", ownerEmails);
        }

        String iamSubject = "[groupings] Owner request to retire " + groupingName;
        String iamBody = buildIamTeamEmailBody(groupingPath, requestorEmail);
        if (!sendEmail(iamTeamRecipient, iamSubject, iamBody)) {
            return retirementResult(false, "Failed to send the IAM retirement request email.", ownerEmails);
        }

        if (ownerEmails.isEmpty()) {
            logger.warn("No owner emails found for grouping: " + groupingPath);
            return retirementResult(true, "Retirement request email was sent to the IAM Team.", ownerEmails);
        }

        String ownersSubject = "Request sent to IAM to retire grouping " + groupingName;
        String ownersBody = buildOwnersEmailBody(groupingName, description, groupingPath, requestorName);
        if (!sendEmail(ownerEmails.toArray(new String[0]), ownersSubject, ownersBody)) {
            return new RetireGroupingResult("PARTIAL_SUCCESS",
                    "Your retirement request was sent to IAM, but we couldn't notify "
                            + "the grouping owners. Do not submit another retirement request.",
                    ownerEmails);
        }

        return retirementResult(true, "Retirement request emails were sent.", ownerEmails);
    }

    private RetireGroupingResult retirementResult(boolean successful, String resultMessage,
            List<String> ownerRecipients) {
        return new RetireGroupingResult(successful ? "SUCCESS" : "FAILURE", resultMessage, ownerRecipients);
    }

    private boolean sendEmail(String recipient, String subject, String body) {
        return sendEmail(new String[] { recipient }, subject, body);
    }

    private boolean sendEmail(String[] recipients, String subject, String body) {
        SimpleMailMessage msg = new SimpleMailMessage();
        msg.setTo(recipients);
        msg.setFrom(from);
        msg.setText(body);
        msg.setSubject(subject);

        try {
            javaMailSender.send(msg);
            logger.info("Email sent successfully with subject: " + subject);
            return true;
        } catch (MailException ex) {
            logger.error("Error sending email with subject: " + subject, ex);
            return false;
        }
    }

    private String buildIamTeamEmailBody(String groupingPath, String requestorEmail) {
        StringBuilder body = new StringBuilder();
        body.append("Grouping to retire: ").append(groupingPath).append("\n\n");
        body.append("Requesting by owner: ").append(requestorEmail).append("\n\n");
        body.append("The IAM team will follow up with the requestor in order to determine the disposition ")
                .append("of any sync destinations such as LISTSERV lists or Google groups before the grouping is ")
                .append("retired.\n\n");
        body.append("An owners notification will be sent after this request email is sent.");
        return body.toString();
    }

    private String buildOwnersEmailBody(String groupingName, String description, String groupingPath,
            String requestorName) {
        StringBuilder body = new StringBuilder();
        body.append("This is an automated notification to inform you that the IAM team has received a request from ")
                .append(requestorName)
                .append(" to retire the following grouping:\n\n");
        body.append("  o Name: ").append(groupingName).append(" - ").append(description).append("\n");
        body.append("  o Path: ").append(groupingPath).append("\n\n");
        body.append("The IAM team will follow up with the requestor in order to determine the disposition ")
                .append("of any sync destinations such as LISTSERV lists or Google groups before the grouping is ")
                .append("retired.\n\n");
        body.append("If you have any questions please contact the requestor, or the IAM team at ")
                .append("<its-iam-help@lists.hawaii.edu>.");
        return body.toString();
    }

    public void reportGrouperFailure(String path, GrouperException failure) {
        if (failure.markReported()) {
            String summary = failure.getMessage() + " (" + failure.causeType() + ")";
            logger.error("Grouper unavailable for " + path + " - " + summary);
            if (isEnabled) {
                queueGrouperFailure(new GrouperFailure(path, summary), failure);
            }
        }
    }

    private void queueGrouperFailure(GrouperFailure entry, GrouperException failure) {
        synchronized (grouperDigests) {
            Instant now = currentTime();
            GrouperDigest digest = grouperDigests.peekLast();
            if (digest == null || !now.isBefore(digest.endsAt)) {
                digest = new GrouperDigest(now, failure.causeType(), representativeTrace(failure));
                grouperDigests.addLast(digest);
            }
            digest.failures.merge(entry, 1L, Long::sum);
            digest.total++;
        }
    }

    @Scheduled(fixedDelay = 1000)
    public void sendDueGrouperDigests() {
        GrouperDigest digest;
        while ((digest = pollDueGrouperDigest()) != null) {
            if (isEnabled) {
                sendGrouperDigest(digest);
            }
        }
    }

    private GrouperDigest pollDueGrouperDigest() {
        synchronized (grouperDigests) {
            GrouperDigest digest = grouperDigests.peekFirst();
            if (digest != null && !currentTime().isBefore(digest.endsAt)) {
                return grouperDigests.removeFirst();
            }
            return null;
        }
    }

    private void sendGrouperDigest(GrouperDigest digest) {
        String hostname = "Unknown Host";
        try {
            hostname = getLocalHost().getHostName();
        } catch (UnknownHostException ex) {
            logger.warn("Could not resolve API host name for Grouper failure digest");
        }

        StringBuilder body = new StringBuilder()
                .append("Cause of Response: Grouper requests failed after the API's permitted attempts.\n")
                .append("Exception Thrown: GrouperException (representative cause: ")
                .append(digest.causeType).append(")\n")
                .append("Host Name: ").append(hostname).append('\n')
                .append("Time Window (UTC): ").append(digest.startsAt).append(" to ").append(digest.endsAt).append('\n')
                .append("Total Failures: ").append(digest.total).append("\n\n");
        digest.failures.forEach((entry, count) -> body
                .append("Endpoint: ").append(entry.path()).append('\n')
                .append("Failure: ").append(entry.summary()).append('\n')
                .append("Occurrences: ").append(count).append("\n\n"));
        body.append("Representative API Stack Trace:\n").append(digest.trace);

        SimpleMailMessage message = new SimpleMailMessage();
        message.setTo(recipient);
        message.setFrom(from);
        message.setSubject("(" + environment + ") UH Groupings API - Grouper unavailable");
        message.setText(body.toString());
        try {
            javaMailSender.send(message);
        } catch (MailException ex) {
            logger.warn("Could not send Grouper failure digest (" + ex.getClass().getSimpleName() + ")");
        }
    }

    // Exception messages from upstream libraries can include request data.
    private static String representativeTrace(GrouperException failure) {
        StringBuilder trace = new StringBuilder();
        for (Throwable cause : ExceptionUtils.getThrowableList(failure)) {
            if (!trace.isEmpty()) {
                trace.append("Caused by: ");
            }
            trace.append(cause.getClass().getName()).append('\n');
            StackTraceElement[] frames = cause.getStackTrace();
            int framesToInclude = Math.min(frames.length, MAX_FRAMES_PER_CAUSE);
            for (int index = 0; index < framesToInclude; index++) {
                trace.append("    at ").append(frames[index]).append('\n');
            }
            if (framesToInclude < frames.length) {
                trace.append("    ... ").append(frames.length - framesToInclude).append(" frames omitted\n");
            }
            if (trace.length() > MAX_TRACE_LENGTH) {
                return trace.substring(0, MAX_TRACE_LENGTH) + "\n[Trace truncated]\n";
            }
        }
        return trace.toString();
    }

    Instant currentTime() {
        return Instant.now();
    }

    private record GrouperFailure(String path, String summary) {}

    private static final class GrouperDigest {
        private final Instant startsAt;
        private final Instant endsAt;
        private final String causeType;
        private final String trace;
        private final Map<GrouperFailure, Long> failures = new LinkedHashMap<>();
        private long total;

        private GrouperDigest(Instant startsAt, String causeType, String trace) {
            this.startsAt = startsAt;
            this.endsAt = startsAt.plus(GROUPER_DIGEST_WINDOW);
            this.causeType = causeType;
            this.trace = trace;
        }
    }

    public void setEnabled(boolean enabled) {
        this.isEnabled = enabled;
    }

    public boolean isEnabled() {
        return isEnabled;
    }

    public void setRecipient(String recipient) {
        this.recipient = recipient;
    }

    public void setEnvironment(String environment) { this.environment = environment; }

    public String getEnvironment() { return environment; }

    public InetAddress getLocalHost() throws UnknownHostException {
        return InetAddress.getLocalHost();
    }

}
