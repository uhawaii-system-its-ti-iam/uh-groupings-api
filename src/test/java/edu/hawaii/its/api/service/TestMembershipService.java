package edu.hawaii.its.api.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;

import edu.hawaii.its.api.controller.WithMockUhAdmin;
import edu.hawaii.its.api.groupings.ManageSubjectResults;
import edu.hawaii.its.api.type.ManageSubjectResult;
import edu.hawaii.its.api.type.MembershipResult;
import edu.hawaii.its.api.wrapper.Subject;
import edu.internet2.middleware.grouperClient.api.GcGroupDelete;
import edu.internet2.middleware.grouperClient.api.GcGroupSave;
import edu.internet2.middleware.grouperClient.api.GcStemDelete;
import edu.internet2.middleware.grouperClient.ws.beans.WsGroup;
import edu.internet2.middleware.grouperClient.ws.beans.WsGroupLookup;
import edu.internet2.middleware.grouperClient.ws.beans.WsGroupToSave;
import edu.internet2.middleware.grouperClient.ws.beans.WsStemLookup;
import edu.internet2.middleware.grouperClient.ws.beans.WsSubjectLookup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import edu.hawaii.its.api.configuration.SpringBootWebApplication;
import edu.hawaii.its.api.exception.AccessDeniedException;
import edu.hawaii.its.api.exception.UhIdentifierNotFoundException;

@ActiveProfiles("integrationTest")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(classes = { SpringBootWebApplication.class })
public class TestMembershipService {

    @Value("${groupings.api.test.grouping_many}")
    private String GROUPING;

    @Value("${groupings.api.test.grouping_true_empty}")
    private String EMPTY_GROUPING;

    @Value("${groupings.api.test.grouping_many_basis}")
    private String GROUPING_BASIS;

    @Value("${groupings.api.test.grouping_many_include}")
    private String GROUPING_INCLUDE;

    @Value("${groupings.api.test.grouping_many_exclude}")
    private String GROUPING_EXCLUDE;

    @Value("${groupings.api.test.grouping_many_owners}")
    private String GROUPING_OWNERS;

    @Value("${groupings.api.test.owner_grouping}")
    private String OWNER_GROUPING;

    @Value("${groupings.api.grouping_admins}")
    private String GROUPING_ADMINS;

    @Value("${groupings.api.test.admin_user}")
    private String ADMIN;

    @Autowired
    private MembershipService membershipService;

    @Autowired
    private GroupingsService groupingsService;

    @Autowired
    private GrouperService grouperService;

    @Autowired
    private UpdateMemberService updateMemberService;

    @Autowired
    private MemberService memberService;

    @Autowired
    private UhIdentifierGenerator uhIdentifierGenerator;

    private List<String> testUids;

    @BeforeEach
    public void init() {
        assertTrue(memberService.isAdmin(ADMIN));
        testUids = uhIdentifierGenerator.getRandomMembers(5).getUids();
        testUids.forEach(testUid -> {
            grouperService.removeMember(ADMIN, GROUPING_ADMINS, testUid);
            grouperService.removeMember(ADMIN, GROUPING_INCLUDE, testUid);
            grouperService.removeMember(ADMIN, GROUPING_EXCLUDE, testUid);
            grouperService.removeMember(ADMIN, GROUPING_OWNERS, testUid);
        });
    }

    @Test
    public void membershipResultsTest() {
        grouperService.removeMember(ADMIN, GROUPING_BASIS, testUids.get(0));

        // Should not throw an exception if user has a valid uid.
        grouperService.addMember(ADMIN, GROUPING_ADMINS, testUids.get(0));
        try {
            membershipService.membershipResults(testUids.get(0));
        } catch (UhIdentifierNotFoundException e) {
            fail("Should not throw an exception if user passed is valid.");
        }
        grouperService.removeMember(ADMIN, GROUPING_ADMINS, testUids.get(0));

        // Should throw an exception if uid passed is bogus.
        try {
            membershipService.membershipResults("bogusUser");
            fail("Should throw an exception if user passed is bogus.");
        } catch (UhIdentifierNotFoundException e) {
            assertEquals("404 NOT_FOUND \"bogusUser\"", e.getMessage());
        }

        grouperService.addMember(ADMIN, GROUPING_BASIS, testUids.get(0));
    }

    /**
     * The admins group is not a grouping, so a user listed in it must not get it as a membership. Every membership
     * must be a grouping or a curated grouping.
     */
    @Test
    public void membershipResultsListsOnlyGroupingsTest() {
        String testUid = testUids.get(0);
        grouperService.addMember(ADMIN, GROUPING_INCLUDE, testUid);
        grouperService.addMember(ADMIN, GROUPING_ADMINS, testUid);
        try {
            List<String> paths = membershipService.membershipResults(testUid).getResults().stream()
                    .map(MembershipResult::getPath)
                    .collect(Collectors.toList());

            assertTrue(paths.contains(GROUPING));
            assertFalse(paths.contains(GROUPING_ADMINS));
            List<String> groupingPaths = groupingsService.groupingPaths();
            List<String> curatedPaths = groupingsService.curatedGroupings();
            for (String path : paths) {
                assertTrue(groupingPaths.contains(path) || curatedPaths.contains(path),
                        path + " is neither a grouping nor a curated grouping");
            }
        } finally {
            grouperService.removeMember(ADMIN, GROUPING_ADMINS, testUid);
            grouperService.removeMember(ADMIN, GROUPING_INCLUDE, testUid);
        }
    }

    /**
     * A group that is not a grouping can have a :basis group under its own path, so its path looks like a grouping's.
     * A user listed in both must not get it as a membership. The test creates the two groups next to the test
     * grouping and deletes them afterwards.
     */
    @Test
    public void membershipResultsLeavesOutNonGroupingWithBasisSiblingTest() {
        String testUid = testUids.get(0);
        String nonGrouping = GROUPING + "-non-grouping";
        String nonGroupingBasis = nonGrouping + ":basis";
        try {
            saveGroup(nonGrouping);
            saveGroup(nonGroupingBasis);
            assertFalse(groupingsService.groupingPaths().contains(nonGrouping));
            grouperService.addMember(ADMIN, nonGrouping, testUid);
            grouperService.addMember(ADMIN, nonGroupingBasis, testUid);
            grouperService.addMember(ADMIN, GROUPING_INCLUDE, testUid);

            List<String> allGroupPaths = groupingsService.allGroupPaths(testUid);
            assertTrue(allGroupPaths.contains(nonGrouping));
            assertTrue(allGroupPaths.contains(nonGroupingBasis));

            List<String> paths = membershipService.membershipResults(testUid).getResults().stream()
                    .map(MembershipResult::getPath)
                    .collect(Collectors.toList());

            assertTrue(paths.contains(GROUPING));
            assertFalse(paths.contains(nonGrouping));
            assertFalse(paths.contains(nonGroupingBasis));
        } finally {
            grouperService.removeMember(ADMIN, GROUPING_INCLUDE, testUid);
            deleteGroup(nonGroupingBasis);
            deleteGroup(nonGrouping);
            deleteStem(nonGrouping);
        }
    }

    /**
     * A curated grouping the user is listed in is returned exactly once.
     */
    @Test
    public void membershipResultsListsCuratedGroupingOnceTest() {
        String curatedPath = null;
        String member = null;
        for (String path : groupingsService.curatedGroupings()) {
            member = grouperService.getMembersResult(ADMIN, path, 1, 20, "name", true).getSubjects().stream()
                    .map(Subject::getUhUuid)
                    .filter(uhUuid -> uhUuid.matches("\\d{8}"))
                    .findFirst()
                    .orElse(null);
            if (member != null) {
                curatedPath = path;
                break;
            }
        }
        assertNotNull(curatedPath, "Grouper has no curated grouping with a person in it");

        List<String> paths = membershipService.membershipResults(member).getResults().stream()
                .map(MembershipResult::getPath)
                .collect(Collectors.toList());

        assertEquals(1, Collections.frequency(paths, curatedPath), curatedPath + " is not listed exactly once");
        assertEquals(new HashSet<>(paths).size(), paths.size(), "A membership is listed more than once");
    }

    @Test
    @WithMockUhAdmin
    public void manageSubjectResultsTest() {
        ManageSubjectResults manageSubjectResults;

        // Should not be a member.
        manageSubjectResults = membershipService.manageSubjectResults(ADMIN, testUids.get(0));
        assertTrue(manageSubjectResults.getResults().stream()
                .noneMatch(membership -> membership.getPath().equals(GROUPING) && !membership.isInBasisAndInclude()));

        // Should be a member after added.
        grouperService.addMember(ADMIN, GROUPING_OWNERS, testUids.get(0));
        grouperService.addMember(ADMIN, GROUPING_INCLUDE, testUids.get(0));
        grouperService.addMember(ADMIN, GROUPING_EXCLUDE, testUids.get(0));
        grouperService.addMember(ADMIN, GROUPING_BASIS, testUids.get(0));
        manageSubjectResults = membershipService.manageSubjectResults(ADMIN, testUids.get(0));
        ManageSubjectResult manageSubjectResult = manageSubjectResults.getResults().stream()
                .filter(m -> m.getPath().equals(GROUPING)).findAny().orElse(null);
        assertNotNull(manageSubjectResult);
        assertEquals(GROUPING, manageSubjectResult.getPath());
        assertTrue(manageSubjectResult.isInExclude());
        assertTrue(manageSubjectResult.isInBasisAndInclude());
        assertTrue(manageSubjectResult.isInInclude());
        assertTrue(manageSubjectResult.isInOwner());

        // Clean up.
        grouperService.removeMember(ADMIN, GROUPING_OWNERS, testUids.get(0));
        grouperService.removeMember(ADMIN, GROUPING_INCLUDE, testUids.get(0));
        grouperService.removeMember(ADMIN, GROUPING_EXCLUDE, testUids.get(0));
        grouperService.removeMember(ADMIN, GROUPING_BASIS, testUids.get(0));

        // Should not throw an exception if current user is an admin and does not match uid.
        grouperService.addMember(ADMIN, GROUPING_ADMINS, testUids.get(0));
        try {
            membershipService.manageSubjectResults(testUids.get(0), testUids.get(1));
        } catch (AccessDeniedException e) {
            fail("Should not throw an exception if current user is an admin and does not match uid.");
        }
        grouperService.removeMember(ADMIN, GROUPING_ADMINS, testUids.get(0));

        // Should not throw an exception if current user is an admin and does match uid.
        grouperService.addMember(ADMIN, GROUPING_ADMINS, testUids.get(0));
        try {
            membershipService.manageSubjectResults(testUids.get(0), testUids.get(0));
        } catch (AccessDeniedException e) {
            fail("Should not throw an exception if current user is an admin and does match uid.");
        }
        grouperService.removeMember(ADMIN, GROUPING_ADMINS, testUids.get(0));

        // Should return and empty list if uid passed is bogus.
        manageSubjectResults = membershipService.manageSubjectResults(ADMIN, "bogusUser");
        assertTrue(manageSubjectResults.getResults().isEmpty());
    }

    /**
     * A person listed in an owner-grouping owns whatever that owner-grouping owns, which is not otherwise visible in
     * Manage Person, so the grouping used as the owner-grouping is flagged.
     */
    @Test
    public void manageSubjectResultsFlagsOwnerGroupingTest() {
        updateMemberService.addIncludeMembers(ADMIN, OWNER_GROUPING, List.of(testUids.get(0)));
        try {
            updateMemberService.removeOwnerGroupingOwnerships(ADMIN, GROUPING, List.of(OWNER_GROUPING));

            ManageSubjectResult result = ownerGroupingResult();
            assertNotNull(result);
            assertFalse(result.isOwnerGrouping());

            updateMemberService.addOwnerGroupingOwnerships(ADMIN, GROUPING, List.of(OWNER_GROUPING));
            result = ownerGroupingResult();
            assertNotNull(result);
            assertTrue(result.isOwnerGrouping());
        } finally {
            updateMemberService.removeOwnerGroupingOwnerships(ADMIN, GROUPING, List.of(OWNER_GROUPING));
            updateMemberService.removeIncludeMembers(ADMIN, OWNER_GROUPING, List.of(testUids.get(0)));
        }
    }

    /**
     * Helper - manageSubjectResultsFlagsOwnerGroupingTest
     */
    private ManageSubjectResult ownerGroupingResult() {
        return membershipService.manageSubjectResults(ADMIN, testUids.get(0)).getResults().stream()
                .filter(result -> result.getPath().equals(OWNER_GROUPING)).findAny().orElse(null);
    }

    @Test
    public void manageSubjectResultsNonAdminTest() {
        // Should throw an exception if bogus-admin is passed as owner.
        try {
            membershipService.manageSubjectResults("bogus-admin", testUids.get(0));
            fail("Should throw exception if bogus-admin is passed as owner.");
        } catch (AccessDeniedException e) {
            assertEquals("Insufficient Privileges", e.getMessage());
        }

        // Should not throw an exception if current user matches uid and is not an admin.
        try {
            membershipService.manageSubjectResults(testUids.get(0), testUids.get(0));
        } catch (AccessDeniedException e) {
            fail("Should not throw an exception if current user matches uid and is not an admin.");
        }

        // Should throw an exception when a non-admin user attempts to fetch memberships of another member.
        try {
            membershipService.manageSubjectResults(testUids.get(0), testUids.get(1));
            fail("Should throw an exception when a non-admin user attempts to fetch memberships of another member.");
        } catch (AccessDeniedException e) {
            assertEquals("Insufficient Privileges", e.getMessage());
        }
    }

    @Test
    public void getNumberOfMembershipsTest() {
        List<String> testUidList = Arrays.asList(testUids.get(0));
        updateMemberService.removeIncludeMembers(ADMIN, EMPTY_GROUPING, testUidList);
        updateMemberService.removeExcludeMembers(ADMIN, EMPTY_GROUPING, testUidList);

        int results = membershipService.numberOfMemberships(testUidList.get(0));
        updateMemberService.addIncludeMembers(ADMIN, EMPTY_GROUPING, testUidList);
        assertTrue(membershipService.numberOfMemberships(testUidList.get(0)) > results);
        updateMemberService.removeIncludeMembers(ADMIN, EMPTY_GROUPING, testUidList);

        // Should have groups for user in include, basis, and not exclude only.
        testUidList = Arrays.asList(testUids.get(0));

        results = membershipService.numberOfMemberships(testUidList.get(0));
        updateMemberService.addIncludeMembers(ADMIN, EMPTY_GROUPING, testUidList);
        updateMemberService.addExcludeMembers(ADMIN, EMPTY_GROUPING, testUidList);

        assertEquals(membershipService.numberOfMemberships(testUidList.get(0)), results);
        updateMemberService.removeIncludeMembers(ADMIN, EMPTY_GROUPING, testUidList);
        updateMemberService.removeExcludeMembers(ADMIN, EMPTY_GROUPING, testUidList);
    }

    /**
     * Create the group at groupPath, and the folders above it, if it does not exist.
     */
    private void saveGroup(String groupPath) {
        WsGroup group = new WsGroup();
        group.setName(groupPath);
        group.setDisplayExtension(groupPath.substring(groupPath.lastIndexOf(':') + 1));
        WsGroupToSave groupToSave = new WsGroupToSave();
        groupToSave.setWsGroupLookup(new WsGroupLookup(groupPath, null));
        groupToSave.setWsGroup(group);
        groupToSave.setSaveMode("INSERT_OR_UPDATE");
        groupToSave.setCreateParentStemsIfNotExist("T");
        new GcGroupSave()
                .assignContentType("text/x-json")
                .assignActAsSubject(adminLookup())
                .addGroupToSave(groupToSave)
                .execute();
    }

    private void deleteGroup(String groupPath) {
        new GcGroupDelete()
                .assignContentType("text/x-json")
                .assignActAsSubject(adminLookup())
                .addGroupLookup(new WsGroupLookup(groupPath, null))
                .execute();
    }

    private void deleteStem(String stemPath) {
        new GcStemDelete()
                .assignContentType("text/x-json")
                .assignActAsSubject(adminLookup())
                .addStemLookup(new WsStemLookup(stemPath, null))
                .execute();
    }

    private WsSubjectLookup adminLookup() {
        WsSubjectLookup lookup = new WsSubjectLookup();
        if (ADMIN.matches("\\d{8}")) {
            lookup.setSubjectId(ADMIN);
        } else {
            lookup.setSubjectIdentifier(ADMIN);
        }
        return lookup;
    }

    /**
     * Helper - getRandomLocalDateTimeBetween
     * Get a random number between start and end.
     */
    private static int getRandomNumberBetween(int start, int end) {
        return start + (int) Math.round(Math.random() * (end - start));
    }
}
