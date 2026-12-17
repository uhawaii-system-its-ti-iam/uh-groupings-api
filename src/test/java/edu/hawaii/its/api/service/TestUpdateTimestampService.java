package edu.hawaii.its.api.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.FileInputStream;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import edu.hawaii.its.api.configuration.SpringBootWebApplication;
import edu.hawaii.its.api.groupings.GroupingAddResults;
import edu.hawaii.its.api.groupings.GroupingResult;
import edu.hawaii.its.api.groupings.GroupingTimestampResults;
import edu.hawaii.its.api.util.JsonUtil;
import edu.hawaii.its.api.wrapper.AddMembersResults;

import edu.internet2.middleware.grouperClient.ws.beans.WsAddMemberResults;

@ActiveProfiles("integrationTest")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = { SpringBootWebApplication.class })
public class TestUpdateTimestampService {

    private static Properties properties;
    @Autowired
    private UpdateTimestampService timestampService;

    @Value("${groupings.api.test.grouping_many}")
    private String groupingMany;

    @BeforeAll
    public static void beforeAll() throws Exception {
        Path path = Paths.get("src/test/resources");
        Path file = path.resolve("grouper.test.properties");
        properties = new Properties();
        properties.load(new FileInputStream(file.toFile()));
    }

    @Test
    public void concurrentUpdatesOfOneGrouping() throws Exception {
        // Like enabling five sync destinations at once: before updates of one group were run one at a time, all but
        // one of these failed Grouper's optimistic lock check (INVALID_QUERY). A failed update now returns an empty
        // result instead of throwing, so each result must be checked.
        int updates = 5;
        GroupingResult groupingResult = new GroupingResult() {
            @Override
            public String getResultCode() {
                return "SUCCESS";
            }

            @Override
            public String getGroupPath() {
                return groupingMany;
            }
        };
        java.util.concurrent.ExecutorService pool = Executors.newFixedThreadPool(updates);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<GroupingTimestampResults>> futures = new ArrayList<>();
            for (int i = 0; i < updates; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return timestampService.update(groupingResult);
                }));
            }
            start.countDown();
            for (Future<GroupingTimestampResults> future : futures) {
                GroupingTimestampResults results = future.get(2, TimeUnit.MINUTES);
                assertEquals("SUCCESS", results.getResultCode());
                assertEquals(List.of(groupingMany), results.getGroupPaths());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void updateFailure() {
        String json = propertyValue("ws.add.member.results.failure");
        WsAddMemberResults wsAddMemberResults = JsonUtil.asObject(json, WsAddMemberResults.class);
        AddMembersResults addMembersResults = new AddMembersResults(wsAddMemberResults);
        GroupingAddResults groupingAddResults = new GroupingAddResults(addMembersResults);
        GroupingTimestampResults groupingsTimestampResults = timestampService.update(groupingAddResults);
        assertNotNull(groupingAddResults);
        for (Boolean aBoolean : groupingsTimestampResults.isTimeUpdatedList()) {
            assertFalse(aBoolean);
        }
    }

    @Test
    public void updateSuccess() {
        String json = propertyValue("ws.add.member.results.success.include.timestamp");
        GroupingAddResults groupingResult = JsonUtil.asObject(json, GroupingAddResults.class);
        GroupingTimestampResults groupingsTimestampResults = timestampService.update(groupingResult);

        assertEquals("SUCCESS", groupingsTimestampResults.getResultCode());
        assertEquals(1, groupingsTimestampResults.getGroupPaths().size());
    }

    @Test
    public void updateOwnersList() {
        String json = propertyValue("ws.add.member.results.success.owners.timestamp");
        GroupingAddResults groupingResult = JsonUtil.asObject(json, GroupingAddResults.class);
        GroupingTimestampResults groupingsTimestampResults = timestampService.update(groupingResult);

        assertEquals(groupingsTimestampResults.getCurrentUpdatedTimeList().get(0),
                groupingsTimestampResults.getCurrentUpdatedTimeList().get(1));
        assertEquals("SUCCESS", groupingsTimestampResults.getResultCode());
        assertEquals(2, groupingsTimestampResults.getGroupPaths().size());
    }

    @Test
    public void updateAdminTest() {
        String json = propertyValue("ws.add.member.results.success.admin.timestamp");
        WsAddMemberResults wsAddMemberResults = JsonUtil.asObject(json, WsAddMemberResults.class);
        AddMembersResults addMembersResults = new AddMembersResults(wsAddMemberResults);
        GroupingAddResults groupingAddResults = new GroupingAddResults(addMembersResults);
        GroupingTimestampResults groupingsTimestampResults = timestampService.update(groupingAddResults);

        assertEquals("SUCCESS", groupingsTimestampResults.getResultCode());
        assertEquals(1, groupingsTimestampResults.getGroupPaths().size());
    }

    private String propertyValue(String key) {
        return properties.getProperty(key);
    }
}
