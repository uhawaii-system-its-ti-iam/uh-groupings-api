package edu.hawaii.its.api.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import edu.hawaii.its.api.exception.UhIdentifierNotFoundException;
import edu.hawaii.its.api.groupings.ManageSubjectResults;
import edu.hawaii.its.api.groupings.MembershipResults;
import edu.hawaii.its.api.type.ManageSubjectResult;
import edu.hawaii.its.api.type.MembershipResult;
import edu.hawaii.its.api.wrapper.Group;

@ExtendWith(MockitoExtension.class)
class MembershipServiceTest {

    private static final String CURRENT_USER = "testiwta";
    private static final String UH_UUID = "99997010";

    // The composite grouping path. Grouper itself computes the composite
    // membership as (basis + include) - exclude. A user appears as a member
    // of this path ONLY if Grouper's composite calculation says so.
    private static final String GROUPING_PATH = "tmp:testiwta:testiwta-aux";
    private static final String GROUPING_NAME = "testiwta-aux";
    private static final String GROUPING_DESCRIPTION = "Test grouping description";

    private static final String BASIS_PATH = GROUPING_PATH + ":basis";
    private static final String INCLUDE_PATH = GROUPING_PATH + ":include";
    private static final String EXCLUDE_PATH = GROUPING_PATH + ":exclude";

    private static final String OWNER_GROUPING_PATH = "tmp:testiwta:testiwta-owner-grouping";

    @Mock
    private SubjectService subjectService;

    @Mock
    private GroupingsService groupingsService;

    @Mock
    private GroupPathService groupPathService;

    @Mock
    private MemberService memberService;

    @InjectMocks
    private MembershipService membershipService;

    @Mock
    private Group membershipGrouping;

    @Mock
    private Group ownerGrouping;

    @Captor
    private ArgumentCaptor<List<String>> pathsCaptor;

    @BeforeEach
    void setUp() {
        // Nothing global; each test stubs what it needs so Mockito's strict
        // stubbing can flag unused or incorrect interactions.
    }

    /**
     * Make the mocked filterGroupPaths apply the REAL predicate that the
     * service passes in (e.g. pathHasBasis().or(pathHasInclude())), so the
     * basis and include paths the service finds come from the stubbed
     * group paths.
     */
    private void stubRealPathFiltering() {
        when(groupingsService.filterGroupPaths(anyList(), any()))
                .thenAnswer(invocation -> {
                    List<String> paths = invocation.getArgument(0);
                    Predicate<String> filter = invocation.getArgument(1);
                    return paths.stream().filter(filter).collect(Collectors.toList());
                });
    }

    /**
     * Stub the paths of all the groupings, which the service checks the
     * user's grouping-shaped paths against.
     */
    private void stubGroupingPaths(String... groupingPaths) {
        when(groupingsService.cachedGroupingPaths()).thenReturn(new HashSet<>(Arrays.asList(groupingPaths)));
    }

    @Test
    void membershipResultsThrowsWhenUhIdentifierNotFound() {
        when(subjectService.getValidUhUuid(CURRENT_USER, CURRENT_USER)).thenReturn("");

        assertThrows(UhIdentifierNotFoundException.class,
                () -> membershipService.membershipResults(CURRENT_USER));

        verify(groupingsService, never()).allGroupPaths(CURRENT_USER);
    }

    /**
     * Core regression test for the pagination bug: membership must come from
     * the composite grouping path that Grouper returns, NOT from manually
     * combining basis/include/exclude lists. Here Grouper reports the user as
     * a member of the composite path, so exactly one membership is produced,
     * and only the composite path is sent to getValidGroupings.
     */
    @Test
    void membershipIsDerivedFromCompositePathOnly() {
        when(subjectService.getValidUhUuid(CURRENT_USER, CURRENT_USER)).thenReturn(UH_UUID);
        // Grouper says: user is in basis, include, AND the composite group.
        when(groupingsService.allGroupPaths(CURRENT_USER))
                .thenReturn(Arrays.asList(GROUPING_PATH, BASIS_PATH, INCLUDE_PATH));
        stubRealPathFiltering();
        when(groupingsService.curatedGroupings()).thenReturn(new ArrayList<>());
        stubGroupingPaths(GROUPING_PATH);
        when(membershipGrouping.getGroupPath()).thenReturn(GROUPING_PATH);
        when(membershipGrouping.getDescription()).thenReturn(GROUPING_DESCRIPTION);
        when(groupPathService.getValidGroupings(anyList()))
                .thenReturn(Collections.singletonList(membershipGrouping));
        when(groupingsService.optOutEnabledGroupingPaths(anyList()))
                .thenReturn(Collections.emptyList());

        MembershipResults results = membershipService.membershipResults(CURRENT_USER);

        assertEquals(1, results.getResults().size());
        assertEquals(GROUPING_PATH, results.getResults().get(0).getPath());
        assertEquals(GROUPING_NAME, results.getResults().get(0).getName());

        // Only the composite path — never basis/include/exclude paths — may
        // be used as the source of membership.
        verify(groupPathService).getValidGroupings(pathsCaptor.capture());
        assertEquals(Collections.singletonList(GROUPING_PATH), pathsCaptor.getValue());
    }

    /**
     * The exclusion scenario that broke under pagination: the user is in
     * basis but also in exclude. Grouper's composite calculation therefore
     * does NOT list the user in the composite group, so allGroupPaths
     * contains the basis and exclude paths but NOT the composite path.
     * The service must produce zero memberships — it must not "rediscover"
     * a membership from the basis path.
     */
    @Test
    void excludedUserGetsNoMembershipForThatGrouping() {
        when(subjectService.getValidUhUuid(CURRENT_USER, CURRENT_USER)).thenReturn(UH_UUID);
        // No composite path: Grouper already applied (basis + include) - exclude.
        when(groupingsService.allGroupPaths(CURRENT_USER))
                .thenReturn(Arrays.asList(BASIS_PATH, EXCLUDE_PATH));
        stubRealPathFiltering();
        when(groupingsService.curatedGroupings()).thenReturn(new ArrayList<>());
        stubGroupingPaths(GROUPING_PATH);
        when(groupPathService.getValidGroupings(Collections.emptyList()))
                .thenReturn(Collections.emptyList());
        when(groupingsService.optOutEnabledGroupingPaths(anyList()))
                .thenReturn(Collections.emptyList());

        MembershipResults results = membershipService.membershipResults(CURRENT_USER);

        assertNotNull(results);
        assertTrue(results.getResults().isEmpty(),
                "An excluded user must not be reported as a member; membership "
                        + "must come from Grouper's composite group, not from basis/include lists.");
    }

    @Test
    void membershipResultsSetsOptOutEnabledFlag() {
        when(subjectService.getValidUhUuid(CURRENT_USER, CURRENT_USER)).thenReturn(UH_UUID);
        when(groupingsService.allGroupPaths(CURRENT_USER))
                .thenReturn(Arrays.asList(GROUPING_PATH, BASIS_PATH, INCLUDE_PATH));
        stubRealPathFiltering();
        when(groupingsService.curatedGroupings()).thenReturn(new ArrayList<>());
        stubGroupingPaths(GROUPING_PATH);
        when(membershipGrouping.getGroupPath()).thenReturn(GROUPING_PATH);
        when(membershipGrouping.getDescription()).thenReturn(GROUPING_DESCRIPTION);
        when(groupPathService.getValidGroupings(anyList()))
                .thenReturn(Collections.singletonList(membershipGrouping));
        when(groupingsService.optOutEnabledGroupingPaths(anyList()))
                .thenReturn(Collections.singletonList(GROUPING_PATH));

        MembershipResults results = membershipService.membershipResults(CURRENT_USER);

        assertTrue(results.getResults().get(0).isOptOutEnabled());
    }

    @Test
    void membershipResultsOptOutDisabledWhenNotInOptOutList() {
        when(subjectService.getValidUhUuid(CURRENT_USER, CURRENT_USER)).thenReturn(UH_UUID);
        when(groupingsService.allGroupPaths(CURRENT_USER))
                .thenReturn(Arrays.asList(GROUPING_PATH, BASIS_PATH, INCLUDE_PATH));
        stubRealPathFiltering();
        when(groupingsService.curatedGroupings()).thenReturn(new ArrayList<>());
        stubGroupingPaths(GROUPING_PATH);
        when(membershipGrouping.getGroupPath()).thenReturn(GROUPING_PATH);
        when(membershipGrouping.getDescription()).thenReturn(GROUPING_DESCRIPTION);
        when(groupPathService.getValidGroupings(anyList()))
                .thenReturn(Collections.singletonList(membershipGrouping));
        when(groupingsService.optOutEnabledGroupingPaths(anyList()))
                .thenReturn(Collections.emptyList());

        MembershipResults results = membershipService.membershipResults(CURRENT_USER);

        assertFalse(results.getResults().get(0).isOptOutEnabled());
    }

    /**
     * Regression test: Grouper also lists the user in groups that are not
     * groupings, such as the groups that make up a basis. Their paths end in
     * none of the grouping subgroup names, but they must not be looked up or
     * listed as memberships.
     */
    @Test
    void membershipResultsLeavesOutGroupsThatAreNotGroupings() {
        when(subjectService.getValidUhUuid(CURRENT_USER, CURRENT_USER)).thenReturn(UH_UUID);
        when(groupingsService.allGroupPaths(CURRENT_USER)).thenReturn(Arrays.asList(
                GROUPING_PATH, BASIS_PATH,
                "hawaii.edu:store:hris:uhBargainingUnit:08",
                "hawaii.edu:store:hris:eac:22050031000",
                "uh-settings:groupingAdmins"));
        stubRealPathFiltering();
        when(groupingsService.curatedGroupings()).thenReturn(new ArrayList<>());
        stubGroupingPaths(GROUPING_PATH);
        when(membershipGrouping.getGroupPath()).thenReturn(GROUPING_PATH);
        when(membershipGrouping.getDescription()).thenReturn(GROUPING_DESCRIPTION);
        when(groupPathService.getValidGroupings(anyList()))
                .thenReturn(Collections.singletonList(membershipGrouping));
        when(groupingsService.optOutEnabledGroupingPaths(anyList()))
                .thenReturn(Collections.emptyList());

        MembershipResults results = membershipService.membershipResults(CURRENT_USER);

        verify(groupPathService).getValidGroupings(pathsCaptor.capture());
        assertEquals(Collections.singletonList(GROUPING_PATH), pathsCaptor.getValue());
        assertEquals(1, results.getResults().size());
        assertEquals(GROUPING_PATH, results.getResults().get(0).getPath());
    }

    /**
     * A curated grouping is a group with the curated attribute, not a
     * grouping, so it is listed once, by its full path and with no
     * description, and only when the user is listed in it.
     */
    @Test
    void membershipResultsIncludesCuratedGroupingsUserBelongsTo() {
        String curatedPath = "hawaii.edu:store:test:curated-group";
        String otherCuratedPath = "tmp:other:other-curated"; // user is NOT a member

        when(subjectService.getValidUhUuid(CURRENT_USER, CURRENT_USER)).thenReturn(UH_UUID);
        when(groupingsService.allGroupPaths(CURRENT_USER))
                .thenReturn(Arrays.asList(GROUPING_PATH, BASIS_PATH, curatedPath));
        stubRealPathFiltering();
        // Mutable list required: the service calls retainAll() on it.
        when(groupingsService.curatedGroupings())
                .thenReturn(new ArrayList<>(Arrays.asList(curatedPath, otherCuratedPath)));
        stubGroupingPaths(GROUPING_PATH);
        when(membershipGrouping.getGroupPath()).thenReturn(GROUPING_PATH);
        when(membershipGrouping.getDescription()).thenReturn(GROUPING_DESCRIPTION);
        when(groupPathService.getValidGroupings(anyList()))
                .thenReturn(Collections.singletonList(membershipGrouping));
        when(groupingsService.optOutEnabledGroupingPaths(anyList()))
                .thenReturn(Collections.emptyList());

        MembershipResults results = membershipService.membershipResults(CURRENT_USER);

        // The grouping, then the curated grouping the user is listed in; the
        // curated grouping the user is NOT in was removed by retainAll().
        assertEquals(2, results.getResults().size());
        assertEquals(GROUPING_PATH, results.getResults().get(0).getPath());
        MembershipResult curated = results.getResults().get(1);
        assertEquals(curatedPath, curated.getPath());
        assertEquals(curatedPath, curated.getName());
        assertEquals("", curated.getDescription());

        // The curated grouping is not also looked up as a grouping, which would list it twice.
        verify(groupPathService).getValidGroupings(pathsCaptor.capture());
        assertEquals(Collections.singletonList(GROUPING_PATH), pathsCaptor.getValue());
    }

    /**
     * Regression test: a group that is not a grouping can have a :basis group
     * under its own path, so its path looks like a grouping's. The user is
     * listed in both, but it is not a grouping, so it must not be looked up
     * or listed as a membership.
     */
    @Test
    void membershipResultsLeavesOutNonGroupingWithBasisSibling() {
        String nonGroupingPath = "tmp:testiwta:testiwta-not-a-grouping";

        when(subjectService.getValidUhUuid(CURRENT_USER, CURRENT_USER)).thenReturn(UH_UUID);
        when(groupingsService.allGroupPaths(CURRENT_USER)).thenReturn(Arrays.asList(
                GROUPING_PATH, BASIS_PATH, nonGroupingPath, nonGroupingPath + ":basis"));
        stubRealPathFiltering();
        when(groupingsService.curatedGroupings()).thenReturn(new ArrayList<>());
        stubGroupingPaths(GROUPING_PATH);
        when(membershipGrouping.getGroupPath()).thenReturn(GROUPING_PATH);
        when(membershipGrouping.getDescription()).thenReturn(GROUPING_DESCRIPTION);
        when(groupPathService.getValidGroupings(anyList()))
                .thenReturn(Collections.singletonList(membershipGrouping));
        when(groupingsService.optOutEnabledGroupingPaths(anyList()))
                .thenReturn(Collections.emptyList());

        MembershipResults results = membershipService.membershipResults(CURRENT_USER);

        verify(groupPathService).getValidGroupings(pathsCaptor.capture());
        assertEquals(Collections.singletonList(GROUPING_PATH), pathsCaptor.getValue());
        assertEquals(1, results.getResults().size());
        assertEquals(GROUPING_PATH, results.getResults().get(0).getPath());
    }

    /**
     * A curated grouping is listed once, as a curated grouping, even when its
     * path also passes as a regular grouping membership.
     */
    @Test
    void membershipResultsListsCuratedGroupingOnce() {
        String curatedPath = "hawaii.edu:store:test:curated-group";

        when(subjectService.getValidUhUuid(CURRENT_USER, CURRENT_USER)).thenReturn(UH_UUID);
        when(groupingsService.allGroupPaths(CURRENT_USER)).thenReturn(Arrays.asList(
                GROUPING_PATH, BASIS_PATH, curatedPath, curatedPath + ":include"));
        stubRealPathFiltering();
        when(groupingsService.curatedGroupings()).thenReturn(new ArrayList<>(Arrays.asList(curatedPath)));
        stubGroupingPaths(GROUPING_PATH, curatedPath);
        when(membershipGrouping.getGroupPath()).thenReturn(GROUPING_PATH);
        when(membershipGrouping.getDescription()).thenReturn(GROUPING_DESCRIPTION);
        when(groupPathService.getValidGroupings(anyList()))
                .thenReturn(Collections.singletonList(membershipGrouping));
        when(groupingsService.optOutEnabledGroupingPaths(anyList()))
                .thenReturn(Collections.emptyList());

        MembershipResults results = membershipService.membershipResults(CURRENT_USER);

        verify(groupPathService).getValidGroupings(pathsCaptor.capture());
        assertEquals(Collections.singletonList(GROUPING_PATH), pathsCaptor.getValue());
        List<String> paths = results.getResults().stream()
                .map(MembershipResult::getPath)
                .collect(Collectors.toList());
        assertEquals(Arrays.asList(GROUPING_PATH, curatedPath), paths);
    }

    @Test
    void manageSubjectResultsFlagsOwnerGroupings() {
        when(memberService.isCurrentUserAdmin()).thenReturn(true);
        when(subjectService.getValidUhUuid(CURRENT_USER, CURRENT_USER)).thenReturn(UH_UUID);
        when(groupingsService.allGroupPaths(CURRENT_USER))
                .thenReturn(Arrays.asList(INCLUDE_PATH, OWNER_GROUPING_PATH + ":include"));
        when(membershipGrouping.getGroupPath()).thenReturn(GROUPING_PATH);
        when(ownerGrouping.getGroupPath()).thenReturn(OWNER_GROUPING_PATH);
        when(groupPathService.getValidGroupings(anyList()))
                .thenReturn(Arrays.asList(membershipGrouping, ownerGrouping));
        when(groupingsService.ownerGroupingPaths(anyList()))
                .thenReturn(Collections.singleton(OWNER_GROUPING_PATH));

        ManageSubjectResults results = membershipService.manageSubjectResults(CURRENT_USER, CURRENT_USER);

        assertEquals(2, results.getResults().size());
        assertFalse(findByPath(results, GROUPING_PATH).isOwnerGrouping());
        assertTrue(findByPath(results, OWNER_GROUPING_PATH).isOwnerGrouping());

        // Only the parent grouping paths are sent to the reverse lookup.
        verify(groupingsService).ownerGroupingPaths(pathsCaptor.capture());
        assertEquals(Arrays.asList(GROUPING_PATH, OWNER_GROUPING_PATH), pathsCaptor.getValue());
    }

    @Test
    void manageSubjectResultsLeavesGroupingsUnflaggedWhenOwnerGroupingLookupFails() {
        when(memberService.isCurrentUserAdmin()).thenReturn(true);
        when(subjectService.getValidUhUuid(CURRENT_USER, CURRENT_USER)).thenReturn(UH_UUID);
        when(groupingsService.allGroupPaths(CURRENT_USER))
                .thenReturn(Collections.singletonList(INCLUDE_PATH));
        when(membershipGrouping.getGroupPath()).thenReturn(GROUPING_PATH);
        when(groupPathService.getValidGroupings(anyList()))
                .thenReturn(Collections.singletonList(membershipGrouping));
        when(groupingsService.ownerGroupingPaths(anyList()))
                .thenThrow(new RuntimeException("grouper is unhappy"));

        ManageSubjectResults results = membershipService.manageSubjectResults(CURRENT_USER, CURRENT_USER);

        assertEquals(1, results.getResults().size());
        assertFalse(results.getResults().get(0).isOwnerGrouping());
        assertTrue(results.getResults().get(0).isInInclude());
    }

    private ManageSubjectResult findByPath(ManageSubjectResults results, String path) {
        return results.getResults().stream()
                .filter(result -> path.equals(result.getPath()))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void membershipResultsReturnsEmptyWhenUserHasNoGroupPaths() {
        when(subjectService.getValidUhUuid(CURRENT_USER, CURRENT_USER)).thenReturn(UH_UUID);
        when(groupingsService.allGroupPaths(CURRENT_USER)).thenReturn(Collections.emptyList());
        stubRealPathFiltering();
        when(groupingsService.curatedGroupings()).thenReturn(new ArrayList<>());
        stubGroupingPaths(GROUPING_PATH);
        when(groupPathService.getValidGroupings(Collections.emptyList()))
                .thenReturn(Collections.emptyList());
        when(groupingsService.optOutEnabledGroupingPaths(anyList()))
                .thenReturn(Collections.emptyList());

        MembershipResults results = membershipService.membershipResults(CURRENT_USER);

        assertTrue(results.getResults().isEmpty());
    }
}