package edu.hawaii.its.api.service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import edu.hawaii.its.api.exception.GrouperException;
import edu.hawaii.its.api.groupings.GroupingResult;
import edu.hawaii.its.api.groupings.GroupingTimestampResults;
import edu.hawaii.its.api.util.JsonUtil;
import edu.hawaii.its.api.wrapper.AssignAttributesCommand;
import edu.hawaii.its.api.wrapper.UpdateTimestampCommand;
import edu.hawaii.its.api.wrapper.UpdatedTimestampResults;

/**
 * Update a groupings timestamp attribute. A groupings timestamp should only be updated after certain queries are
 * performed with grouper (see https://uhawaii.atlassian.net/wiki/spaces/SITARd/pages/12944638/UH+Groupings+Design+2.x).
 * After the query occurs the result data should be set to a class which implements GroupingsResult, which
 * can be passed to update the timestamp.
 *
 * Grouper replaces a timestamp by deleting its value and inserting a new one, so concurrent updates of the same
 * group's timestamp (e.g. enabling several sync destinations at once) fail Grouper's optimistic lock check. Updates
 * of the same group therefore run one at a time in this API instance; ExecutorService's retry jitter spreads out
 * the ones that still collide across instances. A timestamp update that fails (with any RuntimeException, usually
 * a GrouperException), or that waits longer than the lock
 * timeout for another update of the same group, is logged and skipped, not thrown, since the operation it follows
 * has already succeeded.
 */
@Service("timestampService")
public class UpdateTimestampService {
    private static final Log logger = LogFactory.getLog(UpdateTimestampService.class);

    // Each group path maps to one of a fixed set of locks, so the locks don't grow with the number of groups.
    private static final int LOCK_STRIPES = 64;

    private static final String ASSIGN_TYPE_GROUP = "group";
    private static final String OPERATION_REMOVE_ATTRIBUTE = "remove_attr";
    // How Grouper reports a timestamp with more than one value, or more than one assignment.
    private static final List<String> DUPLICATE_TIMESTAMP_MESSAGES = List.of(
            "is not multi-valued, but has multiple results",
            "Multiple assignments exist");
    private static final int MAX_CAUSE_DEPTH = 20;

    private final Lock[] locks = new Lock[LOCK_STRIPES];

    private final GroupPathService groupPathService;

    private final ExecutorService exec;

    private final long lockTimeoutMillis;

    public UpdateTimestampService(GroupPathService groupPathService, ExecutorService exec,
            @Value("${groupings.api.timestamp.lock-timeout-millis}") long lockTimeoutMillis) {
        this.groupPathService = groupPathService;
        this.exec = exec;
        this.lockTimeoutMillis = lockTimeoutMillis;
        for (int i = 0; i < LOCK_STRIPES; i++) {
            locks[i] = new ReentrantLock();
        }
    }

    public GroupingTimestampResults update(GroupingResult groupingResult) {
        if (!"SUCCESS".equals(groupingResult.getResultCode())) {
            return new GroupingTimestampResults();
        }
        String groupPath = groupingResult.getGroupPath();
        List<Lock> heldLocks = new ArrayList<>();
        try {
            // Inside the try, since finding an owners group's grouping asks Grouper, which can fail too.
            List<String> groupPaths = getGroupingGroupPaths(groupPath);
            if (!lockAll(locksFor(groupPaths), heldLocks)) {
                logger.warn("Timestamp update skipped for " + groupPaths + "; another update of the same group took "
                        + "longer than " + lockTimeoutMillis + " ms.");
                return new GroupingTimestampResults();
            }
            return updateLastModifiedTimestamp(groupPaths);
        } catch (RuntimeException e) {
            // Usually a GrouperException; also anything unexpected in Grouper's answer, since a timestamp update
            // must never fail the request whose operation already succeeded.
            logger.warn("Timestamp update failed for " + groupPath + "; the operation itself succeeded.", e);
            return new GroupingTimestampResults();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.warn("Timestamp update skipped for " + groupPath + "; interrupted while waiting for another "
                    + "update of the same group.");
            return new GroupingTimestampResults();
        } finally {
            heldLocks.forEach(Lock::unlock);
        }
    }

    /**
     * Take each lock, within lockTimeoutMillis in all, adding each one taken to heldLocks so the caller can release
     * them. Returns false if a lock wasn't free in time.
     */
    private boolean lockAll(List<Lock> groupLocks, List<Lock> heldLocks) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(lockTimeoutMillis);
        for (Lock lock : groupLocks) {
            if (!lock.tryLock(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)) {
                return false;
            }
            heldLocks.add(lock);
        }
        return true;
    }

    /**
     * The locks of the group paths, each once and in stripe order, so that updates of overlapping groups (a grouping
     * and its owners group) always take them in the same order and can't deadlock.
     */
    private List<Lock> locksFor(List<String> groupPaths) {
        boolean[] needed = new boolean[LOCK_STRIPES];
        for (String groupPath : groupPaths) {
            needed[Math.floorMod(groupPath.hashCode(), LOCK_STRIPES)] = true;
        }
        List<Lock> groupLocks = new ArrayList<>();
        for (int i = 0; i < LOCK_STRIPES; i++) {
            if (needed[i]) {
                groupLocks.add(locks[i]);
            }
        }
        return groupLocks;
    }

    private GroupingTimestampResults updateLastModifiedTimestamp(List<String> groupPaths) {
        try {
            return assignTimestamp(groupPaths);
        } catch (GrouperException e) {
            if (!hasDuplicateTimestamps(e)) {
                throw e;
            }
            // Concurrent updates (before they were run one at a time) could leave a group's timestamp with more
            // than one value or assignment, after which Grouper fails every update of it. Remove the timestamp and
            // set it again.
            logger.warn("Timestamp of " + groupPaths + " has more than one value or assignment; removing it and "
                    + "setting it again.");
            exec.execute(new AssignAttributesCommand()
                    .setAssignType(ASSIGN_TYPE_GROUP)
                    .setAssignOperation(OPERATION_REMOVE_ATTRIBUTE)
                    .addGroupPaths(groupPaths)
                    .addAttribute(UpdateTimestampCommand.YYYYMMDDTHHMM)
                    .setRetry(true));
            return assignTimestamp(groupPaths);
        }
    }

    /**
     * Whether the update failed because a timestamp has more than one value ("Attribute is not multi-valued, but has
     * multiple results!") or more than one assignment ("Multiple assignments exist").
     */
    static boolean hasDuplicateTimestamps(Throwable failure) {
        // The depth limit guards against a cause chain that loops back on itself.
        int depth = 0;
        for (Throwable t = failure; t != null && depth < MAX_CAUSE_DEPTH; t = t.getCause(), depth++) {
            String message = t.getMessage();
            if (message != null && DUPLICATE_TIMESTAMP_MESSAGES.stream().anyMatch(message::contains)) {
                return true;
            }
        }
        return false;
    }

    private GroupingTimestampResults assignTimestamp(List<String> groupPaths) {
        UpdatedTimestampResults updatedTimestampResults = exec.execute(new UpdateTimestampCommand()
                .addGroupPaths(groupPaths)
                .setRetry(true));
        GroupingTimestampResults groupingsTimestampResults = new GroupingTimestampResults(updatedTimestampResults);
        logger.debug("GroupingsTimestampResult; + " + JsonUtil.asJson(groupingsTimestampResults));
        return groupingsTimestampResults;
    }

    private List<String> getGroupingGroupPaths(String groupPath) {
        List<String> groupPaths = new ArrayList<>();
        if (groupPathService.isOwnersGroupPath(groupPath)) {
            groupPaths.add(groupPathService.getGroupingPath(groupPath));
        }
        groupPaths.add(groupPath);
        return groupPaths;
    }

}
