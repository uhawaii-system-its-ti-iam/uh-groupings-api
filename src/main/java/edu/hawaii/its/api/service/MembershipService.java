package edu.hawaii.its.api.service;

import static edu.hawaii.its.api.service.PathFilter.memberGroupingPaths;
import static edu.hawaii.its.api.service.PathFilter.nameGroupingPath;
import static edu.hawaii.its.api.service.PathFilter.parentGroupingPath;
import static edu.hawaii.its.api.service.PathFilter.parentGroupingPaths;
import static edu.hawaii.its.api.service.PathFilter.pathHasBasis;
import static edu.hawaii.its.api.service.PathFilter.pathHasInclude;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Service;

import edu.hawaii.its.api.exception.AccessDeniedException;
import edu.hawaii.its.api.exception.UhIdentifierNotFoundException;
import edu.hawaii.its.api.groupings.ManageSubjectResults;
import edu.hawaii.its.api.groupings.MembershipResults;
import edu.hawaii.its.api.type.GroupType;
import edu.hawaii.its.api.type.ManageSubjectResult;
import edu.hawaii.its.api.type.MembershipResult;
import edu.hawaii.its.api.wrapper.Group;

@Service("membershipService")
public class MembershipService {

    private static final Log logger = LogFactory.getLog(MembershipService.class);

    private final SubjectService subjectService;

    private final GroupingsService groupingsService;

    private final GroupPathService groupPathService;

    private final MemberService memberService;

    public MembershipService(SubjectService subjectService,
            GroupingsService groupingsService,
            GroupPathService groupPathService,
            MemberService memberService) {
        this.subjectService = subjectService;
        this.groupingsService = groupingsService;
        this.groupPathService = groupPathService;
        this.memberService = memberService;
    }

    /**
     * Get a list of memberships pertaining to the currentUser. A list of memberships is made up from the groups listings of
     * (basis + include) - exclude.
     */
    public MembershipResults membershipResults(String currentUser) {
        logger.info(String.format("membershipResults; currentUser: %s;", currentUser));

        String uhUuid = subjectService.getValidUhUuid(currentUser, currentUser);
        if (uhUuid.isEmpty()) {
            throw new UhIdentifierNotFoundException(currentUser);
        }
        // Get all group paths the user is listed in from Grouper, which include groups that are not groupings
        List<String> allGroupPaths = groupingsService.allGroupPaths(currentUser);
        // The list of all curated groupings
        List<String> curatedGroupingsPaths = groupingsService.curatedGroupings();
        // Intersect the two lists so curatedGroupingsPaths is all curated paths the uhIdentifier is listed
        curatedGroupingsPaths.retainAll(allGroupPaths);
        // Keep only the composite paths of the groupings the user is a member of. The paths found by their :basis
        // and :include siblings are checked against the groupings, since a group that is not a grouping can have
        // such siblings too. Curated groupings are listed once, below, so they are left out here.
        Set<String> groupingPaths = groupingsService.cachedGroupingPaths();
        List<String> groupingMembershipPaths = memberGroupingPaths(allGroupPaths).stream()
                .filter(groupingPaths::contains)
                .filter(path -> !curatedGroupingsPaths.contains(path))
                .collect(Collectors.toList());
        // Get all basis and include paths to check the opt-out attribute.
        List<String> basisAndInclude =
                groupingsService.filterGroupPaths(allGroupPaths, pathHasBasis().or(pathHasInclude()));
        // Send all the grouping Membership paths to grouper to obtain grouping descriptions.
        List<Group> membershipGroupings = groupPathService.getValidGroupings(groupingMembershipPaths);
        // Get a list of groupings paths of all basis and include groups that have the opt-out attribute.
        List<String> optOutList = groupingsService.optOutEnabledGroupingPaths(parentGroupingPaths(basisAndInclude));

        List<MembershipResult> memberships =
                createMemberships(membershipGroupings, optOutList, curatedGroupingsPaths);
        return new MembershipResults(memberships);
    }

    private List<MembershipResult> createMemberships(List<Group> membershipGroupings, List<String> optOutList,
            List<String> curatedGroupingsPaths) {
        List<MembershipResult> memberships = new ArrayList<>();
        for (Group grouping : membershipGroupings) {
            MembershipResult membershipResult =
                    new MembershipResult(grouping.getGroupPath(), nameGroupingPath(grouping.getGroupPath()),
                            grouping.getDescription());
            membershipResult.setOptOutEnabled(optOutList.contains(membershipResult.getPath()));
            memberships.add(membershipResult);
        }
        for (String grouping : curatedGroupingsPaths) {
            MembershipResult membershipResult = new MembershipResult(grouping, grouping, "");
            memberships.add(membershipResult);
        }
        return memberships;
    }

    /**
     * Get a list of all groupings pertaining to uid (nonfiltered).
     */
    public ManageSubjectResults manageSubjectResults(String currentUser, String uid) {
        logger.info(String.format("manageSubjectResults; currentUser: %s; uid: %s;", currentUser, uid));
        // Use JWT for general admin check instead of querying Grouper
        if (!memberService.isCurrentUserAdmin() && !currentUser.equals(uid)) {
            throw new AccessDeniedException();
        }
        ManageSubjectResults manageSubjectResults = new ManageSubjectResults();
        String uhUuid = subjectService.getValidUhUuid(currentUser, uid);
        if (uhUuid.isEmpty()) {
            return manageSubjectResults;
        }
        List<String> groupPaths;
        try {
            groupPaths = groupingsService.allGroupPaths(uid);
        } catch (Exception e) {
            if (ExecutorService.isTransientTransportFailure(e)) {
                throw e;
            }
            logger.warn("membershipResults;" + e);
            return manageSubjectResults;
        }

        return createMembershipList(groupPaths);
    }

    /**
     * Helper - membershipResults, manageSubjectResults
     */
    private ManageSubjectResults createMembershipList(List<String> groupPaths) {
        Map<String, List<String>> pathMap = new HashMap<>();

        for (String pathToCheck : groupPaths) {
            if (pathToCheck.endsWith(GroupType.INCLUDE.value())
                    || pathToCheck.endsWith(GroupType.EXCLUDE.value())
                    || pathToCheck.endsWith(GroupType.BASIS.value())
                    || pathToCheck.endsWith(GroupType.OWNERS.value())) {
                String parentPath = parentGroupingPath(pathToCheck);
                if (!pathMap.containsKey(parentPath)) {
                    pathMap.put(parentPath, new ArrayList<>());
                }
                pathMap.get(parentPath).add(pathToCheck);
            }
        }

        List<Group> groupingMemberships = groupPathService.getValidGroupings(new ArrayList<>(pathMap.keySet()));

        Set<String> ownerGroupingPaths = ownerGroupingPaths(groupingMemberships);

        List<ManageSubjectResult> results = new ArrayList<>();

        for (Group group : groupingMemberships) {
            String groupingPath = group.getGroupPath();
            List<String> paths = pathMap.get(groupingPath);
            ManageSubjectResult manageSubjectResult = subgroups(paths);
            manageSubjectResult.setPath(groupingPath);
            manageSubjectResult.setName(nameGroupingPath(group.getGroupPath()));
            manageSubjectResult.setOwnerGrouping(ownerGroupingPaths.contains(groupingPath));
            results.add(manageSubjectResult);
        }
        return new ManageSubjectResults(results);
    }

    /**
     * Helper - createMembershipList
     * Which of the groupings are used as an owner-grouping. A grouper failure should not cost the caller the whole
     * table, so an empty set is returned and the groupings are left unflagged.
     */
    private Set<String> ownerGroupingPaths(List<Group> groupings) {
        try {
            return groupingsService.ownerGroupingPaths(groupings.stream().map(Group::getGroupPath).toList());
        } catch (Exception e) {
            if (ExecutorService.isTransientTransportFailure(e)) {
                throw e;
            }
            logger.warn("ownerGroupingPaths failed", e);
            return Collections.emptySet();
        }
    }

    /**
     * Helper - membershipResults, manageSubjectResults
     */
    private ManageSubjectResult subgroups(List<String> paths) {
        ManageSubjectResult membership = new ManageSubjectResult();
        for (String path : paths) {
            if (path.endsWith(GroupType.BASIS.value())) {
                membership.setInBasisAndInclude(true);
            }
            if (path.endsWith(GroupType.INCLUDE.value())) {
                membership.setInInclude(true);
            }
            if (path.endsWith(GroupType.EXCLUDE.value())) {
                membership.setInExclude(true);
            }
            if (path.endsWith(GroupType.OWNERS.value())) {
                membership.setInOwner(true);
            }
        }
        return membership;
    }

    /**
     * Get the number of memberships.
     */
    public Integer numberOfMemberships(String currentUser) {
        logger.debug(String.format("numberOfMemberships; currentUser: %s;", currentUser));
        return membershipResults(currentUser).getResults().size();
    }
}
