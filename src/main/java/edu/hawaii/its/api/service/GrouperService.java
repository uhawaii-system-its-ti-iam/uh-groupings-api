package edu.hawaii.its.api.service;

import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

import edu.hawaii.its.api.wrapper.AddMemberResult;
import edu.hawaii.its.api.wrapper.AddMembersResults;
import edu.hawaii.its.api.wrapper.AssignAttributesResults;
import edu.hawaii.its.api.wrapper.AssignGrouperPrivilegesResult;
import edu.hawaii.its.api.wrapper.FindAttributesResults;
import edu.hawaii.its.api.wrapper.FindGroupsResults;
import edu.hawaii.its.api.wrapper.GetGroupsResults;
import edu.hawaii.its.api.wrapper.GetMembersResult;
import edu.hawaii.its.api.wrapper.GetMembersResults;
import edu.hawaii.its.api.wrapper.GroupAttributeResults;
import edu.hawaii.its.api.wrapper.GroupSaveResults;
import edu.hawaii.its.api.wrapper.HasMembersResults;
import edu.hawaii.its.api.wrapper.RemoveMemberResult;
import edu.hawaii.its.api.wrapper.RemoveMembersResults;
import edu.hawaii.its.api.wrapper.SubjectsResults;

public interface GrouperService {
    HasMembersResults hasMemberResults(String groupPath, String uhIdentifier);

    HasMembersResults hasMembersResults(String currentUser, String groupPath, List<String> uhIdentifiers);

    GroupSaveResults groupSaveResults(String groupingPath, String description);

    FindGroupsResults findGroupsResults(String groupPath);

    FindGroupsResults findGroupsResults(String currentUser, String groupPath);

    FindGroupsResults findGroupsResults(List<String> groupPaths);

    SubjectsResults getSubjects(String uhIdentifier);

    SubjectsResults getSubjects(List<String> uhIdentifiers);

    SubjectsResults getSubjects(List<String> uhIdentifiers, String sourceId, IntConsumer onBatchDone);

    SubjectsResults getSubjects(String groupingPath, String searchString);

    GetMembersResult getImmediateMembers(String currentUser, String groupPath);

    GetMembersResult getImmediateMembers(String currentUser, String groupPath, boolean includeSubjectDetail);

    GetMembersResult getAllMembers(String currentUser, String groupPath);

    GroupAttributeResults groupAttributeResults(String attribute);

    GroupAttributeResults groupAttributeResults(List<String> attributes);

    GroupAttributeResults groupAttributeResults(String attribute, String groupPath);

    GroupAttributeResults groupAttributeResults(String attribute, List<String> groupPaths);

    GroupAttributeResults groupAttributeResults(List<String> attributes, String groupPath);

    GroupAttributeResults groupAttributeResults(String currentUser, List<String> attributes, String groupPath);

    GroupAttributeResults groupAttributeResults(List<String> attributes, List<String> groupPaths);

    GroupAttributeResults membershipAttributeResults(String assignType, String attributeName, String groupPath, String uhIdentifier);

    GroupAttributeResults groupAttributeResult(String groupPath);

    GroupAttributeResults groupAttributeResult(String currentUser, String groupPath);

    GroupAttributeResults groupAttributeResultsForAssignment(String currentUser, String parentAssignmentId, String featureName);

    GroupAttributeResults groupAttributeResultsForAssignment(String currentUser, String parentAssignmentIds);

    GetGroupsResults getGroupsResults(String uhIdentifier);

    GetGroupsResults getGroupsResults(String uhIdentifier, String query);

    GetGroupsResults getGroupsOfGroups(List<String> groupPaths);

    GetMembersResult getMembersResult(String currentUser, String groupPath);

    GetMembersResults getMembersResults(List<String> groupPaths);

    FindAttributesResults findAttributesResults(String attributeTypeName, String searchScope);

    FindAttributesResults findAttributesResults(String currentUser, String attributeTypeName, String searchScope);

    AddMemberResult addMember(String currentUser, String groupPath, String uhIdentifier);

    AddMembersResults addMembers(String currentUser, String groupPath, List<String> uhIdentifiers);

    AddMembersResults addMembers(String currentUser, String groupPath, List<String> uhIdentifiers,
            Map<String, String> sourceIds, IntConsumer onBatchDone);

    AddMembersResults addOwnerGroupings(String currentUser, String groupPath, List<String> ownerGroupings);

    RemoveMemberResult removeMember(String currentUser, String groupPath, String uhIdentifier);

    RemoveMembersResults removeMembers(String currentUser, String groupPath, List<String> uhIdentifiers);

    RemoveMembersResults removeMembers(String currentUser, String groupPath, List<String> uhIdentifiers,
            Map<String, String> sourceIds, IntConsumer onBatchDone);

    RemoveMembersResults removeOwnerGroupings(String currentUser, String groupPath, List<String> ownerGroupings);

    AddMembersResults resetGroupMembers(String groupPath);

    AssignAttributesResults assignAttributesResults(String currentUser, String assignType, String assignOperation, String groupPath, String attributeName);

    AssignAttributesResults assignAttributesResults(String currentUser, String assignType, String assignOperation, String groupPath, String attributeName, boolean retry);

    AssignAttributesResults assignAttributesToAssignmentResults(String currentUser, String assignType, String assignOperation, String ownerAttributeAssignId, String attributeName, boolean retry);

    AssignAttributesResults assignMembershipAttributesResults(String assignType, String assignOperation, String groupPath, String uhIdentifier, String attributeName);

    AssignGrouperPrivilegesResult assignGrouperPrivilegesResult(String currentUser, String groupPath, String privilegeName, String uhIdentifier, boolean isAllowed);

    AssignGrouperPrivilegesResult assignGrouperPrivilegesResult(String currentUser, String groupPath, String privilegeName, String uhIdentifier, boolean isAllowed, boolean retry);

    GetMembersResult getMembersResult(String currentUser, String groupingPath, Integer pageNumber, Integer pageSize, String sortString, Boolean isAscending);

    GetMembersResults getMembersResults(String currentUser, List<String> groupPaths, Integer pageNumber, Integer pageSize, String sortString, Boolean isAscending);
}