package edu.hawaii.its.api.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import edu.hawaii.its.api.exception.GrouperException;
import edu.hawaii.its.api.groupings.GroupingResult;
import edu.hawaii.its.api.groupings.GroupingTimestampResults;
import edu.hawaii.its.api.wrapper.AssignAttributesCommand;
import edu.hawaii.its.api.wrapper.AssignAttributesResults;
import edu.hawaii.its.api.wrapper.UpdateTimestampCommand;
import edu.hawaii.its.api.wrapper.UpdatedTimestampResults;

public class UpdateTimestampServiceTest {

    private static final String GROUPING_PATH = "tmp:test:test-many";
    private static final String OWNERS_PATH = GROUPING_PATH + ":owners";
    private static final long LOCK_TIMEOUT_MILLIS = 5000;
    private static final long SHORT_LOCK_TIMEOUT_MILLIS = 100;

    private ExecutorService exec;
    private GroupPathService groupPathService;
    private UpdateTimestampService timestampService;

    @BeforeEach
    public void setUp() {
        exec = mock(ExecutorService.class);
        groupPathService = mock(GroupPathService.class);
        when(groupPathService.isOwnersGroupPath(OWNERS_PATH)).thenReturn(true);
        when(groupPathService.getGroupingPath(OWNERS_PATH)).thenReturn(GROUPING_PATH);
        timestampService = new UpdateTimestampService(groupPathService, exec, LOCK_TIMEOUT_MILLIS);
    }

    @Test
    public void concurrentUpdatesOfOneGroupingRunOneAtATime() throws Exception {
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        when(exec.execute(any(UpdateTimestampCommand.class))).thenAnswer(invocation -> {
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            Thread.sleep(50);
            inFlight.decrementAndGet();
            return new UpdatedTimestampResults();
        });

        // Like enabling all five sync destinations at once, plus an owner change, which also updates the
        // grouping's timestamp along with its owners group's.
        List<String> groupPaths = List.of(GROUPING_PATH, GROUPING_PATH, GROUPING_PATH, GROUPING_PATH, GROUPING_PATH,
                OWNERS_PATH);
        updateAllAtOnce(groupPaths);

        verify(exec, times(groupPaths.size())).execute(any(UpdateTimestampCommand.class));
        assertEquals(1, maxInFlight.get());
    }

    @Test
    public void updateFailureIsNotThrown() {
        when(exec.execute(any(UpdateTimestampCommand.class)))
                .thenThrow(new GrouperException("GrouperClient execution failed: UpdateTimestampCommand"));

        GroupingTimestampResults results = timestampService.update(successResult(GROUPING_PATH));

        assertEmpty(results);
    }

    @Test
    public void duplicateValuesAreRemovedAndSetAgain() {
        when(exec.execute(any(UpdateTimestampCommand.class)))
                .thenThrow(duplicateValuesFailure())
                .thenReturn(new UpdatedTimestampResults());
        when(exec.execute(any(AssignAttributesCommand.class))).thenReturn(new AssignAttributesResults(null));

        GroupingTimestampResults results = timestampService.update(successResult(GROUPING_PATH));

        assertNotNull(results);
        InOrder inOrder = inOrder(exec);
        inOrder.verify(exec).execute(any(UpdateTimestampCommand.class));
        inOrder.verify(exec).execute(any(AssignAttributesCommand.class));
        inOrder.verify(exec).execute(any(UpdateTimestampCommand.class));
    }

    @Test
    public void failedRepairIsNotThrown() {
        when(exec.execute(any(UpdateTimestampCommand.class))).thenThrow(duplicateValuesFailure());
        when(exec.execute(any(AssignAttributesCommand.class)))
                .thenThrow(new GrouperException("GrouperClient execution failed: AssignAttributesCommand"));

        GroupingTimestampResults results = timestampService.update(successResult(GROUPING_PATH));

        assertEmpty(results);
        verify(exec, times(1)).execute(any(UpdateTimestampCommand.class));
    }

    @Test
    public void otherFailureIsNotRepaired() {
        when(exec.execute(any(UpdateTimestampCommand.class)))
                .thenThrow(new GrouperException("GrouperClient execution failed: UpdateTimestampCommand",
                        new RuntimeException("Row was updated or deleted by another transaction")));

        GroupingTimestampResults results = timestampService.update(successResult(GROUPING_PATH));

        assertEmpty(results);
        verify(exec, never()).execute(any(AssignAttributesCommand.class));
    }

    @Test
    public void duplicateAssignmentsAreRemovedAndSetAgain() {
        when(exec.execute(any(UpdateTimestampCommand.class)))
                .thenThrow(duplicateAssignmentsFailure())
                .thenReturn(new UpdatedTimestampResults());
        when(exec.execute(any(AssignAttributesCommand.class))).thenReturn(new AssignAttributesResults(null));

        GroupingTimestampResults results = timestampService.update(successResult(GROUPING_PATH));

        assertNotNull(results);
        verify(exec, times(1)).execute(any(AssignAttributesCommand.class));
        verify(exec, times(2)).execute(any(UpdateTimestampCommand.class));
    }

    @Test
    public void hasDuplicateTimestamps() {
        assertTrue(UpdateTimestampService.hasDuplicateTimestamps(duplicateValuesFailure()));
        assertTrue(UpdateTimestampService.hasDuplicateTimestamps(duplicateAssignmentsFailure()));
        assertFalse(UpdateTimestampService.hasDuplicateTimestamps(new GrouperException("GROUP_NOT_FOUND")));
        assertFalse(UpdateTimestampService.hasDuplicateTimestamps(
                new GrouperException("failed", new RuntimeException())));

        // A cause chain that loops back on itself ends instead of looping forever.
        RuntimeException first = new RuntimeException("first");
        RuntimeException second = new RuntimeException("second", first);
        first.initCause(second);
        assertFalse(UpdateTimestampService.hasDuplicateTimestamps(first));
    }

    @Test
    public void unexpectedFailureIsNotThrown() {
        // E.g. an answer from Grouper that GroupingTimestampResults can't read.
        when(exec.execute(any(UpdateTimestampCommand.class))).thenThrow(new IndexOutOfBoundsException("0"));

        GroupingTimestampResults results = timestampService.update(successResult(GROUPING_PATH));

        assertEmpty(results);
    }

    @Test
    public void groupPathLookupFailureIsNotThrown() {
        // Finding which groups to timestamp asks Grouper whether the path is an owners group.
        when(groupPathService.isOwnersGroupPath(GROUPING_PATH))
                .thenThrow(new GrouperException("GrouperClient execution failed: FindGroupsCommand"));

        GroupingTimestampResults results = timestampService.update(successResult(GROUPING_PATH));

        assertEmpty(results);
        verify(exec, never()).execute(any(UpdateTimestampCommand.class));
    }

    @Test
    public void failedUpdateReleasesItsLocks() throws Exception {
        when(exec.execute(any(UpdateTimestampCommand.class)))
                .thenThrow(new GrouperException("GrouperClient execution failed: UpdateTimestampCommand"))
                .thenReturn(new UpdatedTimestampResults());
        UpdateTimestampService service =
                new UpdateTimestampService(groupPathService, exec, SHORT_LOCK_TIMEOUT_MILLIS);

        service.update(successResult(OWNERS_PATH));

        // On another thread, since the thread that holds a lock could take it again. An update whose lock
        // was kept would time out and be skipped without calling Grouper.
        GroupingResult result = successResult(GROUPING_PATH);
        CompletableFuture.supplyAsync(() -> service.update(result)).get(10, TimeUnit.SECONDS);

        assertEquals(2, mockingDetails(exec).getInvocations().size());
        verify(exec, times(2)).execute(any(UpdateTimestampCommand.class));
    }

    @Test
    public void updateIsSkippedAfterLockTimeout() throws Exception {
        UpdateTimestampService service =
                new UpdateTimestampService(groupPathService, exec, SHORT_LOCK_TIMEOUT_MILLIS);
        CountDownLatch firstUpdateStarted = new CountDownLatch(1);
        CountDownLatch finishFirstUpdate = new CountDownLatch(1);
        when(exec.execute(any(UpdateTimestampCommand.class))).thenAnswer(invocation -> {
            firstUpdateStarted.countDown();
            finishFirstUpdate.await();
            return new UpdatedTimestampResults();
        });

        GroupingResult firstResult = successResult(GROUPING_PATH);
        CompletableFuture<GroupingTimestampResults> firstUpdate =
                CompletableFuture.supplyAsync(() -> service.update(firstResult));
        try {
            assertTrue(firstUpdateStarted.await(10, TimeUnit.SECONDS));

            // The owners update also needs the grouping's lock, which the first update holds.
            GroupingTimestampResults results = service.update(successResult(OWNERS_PATH));

            assertEmpty(results);
            verify(exec, times(1)).execute(any(UpdateTimestampCommand.class));
        } finally {
            finishFirstUpdate.countDown();
        }
        firstUpdate.get(10, TimeUnit.SECONDS);
    }

    @Test
    public void updateIsSkippedWhenInterruptedWhileWaiting() throws Exception {
        CountDownLatch firstUpdateStarted = new CountDownLatch(1);
        CountDownLatch finishFirstUpdate = new CountDownLatch(1);
        when(exec.execute(any(UpdateTimestampCommand.class))).thenAnswer(invocation -> {
            firstUpdateStarted.countDown();
            finishFirstUpdate.await();
            return new UpdatedTimestampResults();
        });

        GroupingResult firstResult = successResult(GROUPING_PATH);
        CompletableFuture<GroupingTimestampResults> firstUpdate =
                CompletableFuture.supplyAsync(() -> timestampService.update(firstResult));
        try {
            assertTrue(firstUpdateStarted.await(10, TimeUnit.SECONDS));

            GroupingResult secondResult = successResult(GROUPING_PATH);
            Thread.currentThread().interrupt();
            GroupingTimestampResults results;
            try {
                results = timestampService.update(secondResult);
                // The interrupt is kept for the caller.
                assertTrue(Thread.currentThread().isInterrupted());
            } finally {
                Thread.interrupted();
            }

            assertEmpty(results);
            verify(exec, times(1)).execute(any(UpdateTimestampCommand.class));
        } finally {
            finishFirstUpdate.countDown();
        }
        firstUpdate.get(10, TimeUnit.SECONDS);
    }

    @Test
    public void unsuccessfulResultIsNotTimestamped() {
        GroupingResult failure = mock(GroupingResult.class);
        when(failure.getResultCode()).thenReturn("FAILURE");
        when(failure.getGroupPath()).thenReturn(GROUPING_PATH);

        GroupingTimestampResults results = timestampService.update(failure);

        assertEquals("", results.getResultCode());
        verify(exec, never()).execute(any(UpdateTimestampCommand.class));
    }

    private void updateAllAtOnce(List<String> groupPaths) throws Exception {
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(groupPaths.size());
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<GroupingTimestampResults>> futures = new ArrayList<>();
            for (String groupPath : groupPaths) {
                GroupingResult result = successResult(groupPath);
                futures.add(pool.submit(() -> {
                    start.await();
                    return timestampService.update(result);
                }));
            }
            start.countDown();
            for (Future<GroupingTimestampResults> future : futures) {
                // Fails the test instead of hanging it if an update never gets its lock.
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private GroupingResult successResult(String groupPath) {
        GroupingResult result = mock(GroupingResult.class);
        when(result.getResultCode()).thenReturn("SUCCESS");
        when(result.getGroupPath()).thenReturn(groupPath);
        return result;
    }

    // As ExecutorService throws it for Grouper's answer to updating a timestamp with more than one value.
    private GrouperException duplicateValuesFailure() {
        return new GrouperException("GrouperClient execution failed: UpdateTimestampCommand",
                new RuntimeException("Bad response from web service: resultCode: INVALID_QUERY, Problem with "
                        + "AttributeDefName[name=" + UpdateTimestampCommand.YYYYMMDDTHHMM + "], action: assign, "
                        + "java.lang.RuntimeException: Attribute is not multi-valued, but has multiple results! "
                        + UpdateTimestampCommand.YYYYMMDDTHHMM));
    }

    // As ExecutorService throws it for Grouper's answer to updating a timestamp with more than one assignment.
    private GrouperException duplicateAssignmentsFailure() {
        return new GrouperException("GrouperClient execution failed: UpdateTimestampCommand",
                new RuntimeException("Bad response from web service: resultCode: INVALID_QUERY, Problem with "
                        + "AttributeDefName[name=" + UpdateTimestampCommand.YYYYMMDDTHHMM + "], action: assign, "
                        + "java.lang.RuntimeException: Multiple assignments exist: AttributeDefName[name="
                        + UpdateTimestampCommand.YYYYMMDDTHHMM + "], assign"));
    }

    private void assertEmpty(GroupingTimestampResults results) {
        assertEquals("", results.getResultCode());
        assertTrue(results.getGroupPaths().isEmpty());
        assertTrue(results.isTimeUpdatedList().isEmpty());
    }
}
