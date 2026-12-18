package edu.hawaii.its.api.service;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.mockito.Mockito;
import org.mockito.InOrder;

import edu.hawaii.its.api.configuration.GroupingsTestConfiguration;
import edu.hawaii.its.api.configuration.SpringBootWebApplication;
import edu.hawaii.its.api.exception.AccessDeniedException;
import edu.hawaii.its.api.exception.GrouperException;
import edu.hawaii.its.api.exception.InvalidDescriptionException;
import edu.hawaii.its.api.groupings.GroupingPrivilegeResult;
import edu.hawaii.its.api.groupings.GroupingUpdateDescriptionResult;
import edu.hawaii.its.api.groupings.GroupingUpdateOptAttributeResult;
import edu.hawaii.its.api.groupings.GroupingUpdateSyncDestResult;
import edu.hawaii.its.api.groupings.GroupingUpdatedAttributeResult;
import edu.hawaii.its.api.type.GroupType;
import edu.hawaii.its.api.type.OptRequest;
import edu.hawaii.its.api.type.OptType;
import edu.hawaii.its.api.type.PrivilegeType;
import edu.hawaii.its.api.wrapper.AssignAttributesResults;
import edu.hawaii.its.api.wrapper.AssignGrouperPrivilegesResult;
import edu.hawaii.its.api.wrapper.GroupAttributeResults;
import edu.hawaii.its.api.wrapper.GroupAttribute;
import edu.hawaii.its.api.wrapper.AttributesResult;
import edu.hawaii.its.api.wrapper.FindAttributesResults;
import edu.internet2.middleware.grouperClient.ws.beans.WsAttributeDefName;

@ActiveProfiles("localTest")
@SpringBootTest(classes = { SpringBootWebApplication.class })
class GroupingAttributeServiceTest {

    @Autowired
    private GroupingAttributeService groupingAttributeService;

    @MockitoBean
    private GrouperService grouperService;

    @MockitoBean
    private UpdateTimestampService timestampService;

    @Autowired
    private GroupingsTestConfiguration groupingsTestConfiguration;

    @MockitoSpyBean
    private MemberService memberService;

    @MockitoSpyBean
    private GroupingsService groupingsService;

    @Value("${groupings.api.test.admin_user}")
    private String ADMIN;

    @Value("${groupings.api.trio}")
    private String TRIO;

    private final String groupPath = "path:to:grouping";

    private void configureFeatureMetadata(
            String destination,
            String featureName,
            String description) {
        String destinationKey = destination.substring(destination.lastIndexOf(':') + 1);
        String featureStem =
                "uh-settings:attributes:for-groups:uh-grouping:destination-features:" + destinationKey;
        WsAttributeDefName featureDefinition = new WsAttributeDefName();
        featureDefinition.setName(featureName);
        featureDefinition.setDescription(description);

        FindAttributesResults metadataResults = new FindAttributesResults(null);
        metadataResults.setResults(List.of(new AttributesResult(featureDefinition)));
        doReturn(metadataResults)
                .when(grouperService)
                .findAttributesResults(ADMIN, featureStem + ":checkboxes", featureStem);

        String globalFeatureStem =
                "uh-settings:attributes:for-groups:uh-grouping:destination-features:all-destinations";
        FindAttributesResults noGlobalFeatureMetadata = new FindAttributesResults(null);
        noGlobalFeatureMetadata.setResults(List.of());
        doReturn(noGlobalFeatureMetadata)
                .when(grouperService)
                .findAttributesResults(
                        ADMIN, globalFeatureStem + ":checkboxes", globalFeatureStem);
    }

    private void configureNoFeatureMetadata(String destination) {
        String destinationKey = destination.substring(destination.lastIndexOf(':') + 1);
        String featureBase =
                "uh-settings:attributes:for-groups:uh-grouping:destination-features:";
        FindAttributesResults emptyResults = new FindAttributesResults(null);
        emptyResults.setResults(List.of());

        for (String featureStem : List.of(
                featureBase + destinationKey,
                featureBase + "all-destinations")) {
            doReturn(emptyResults)
                    .when(grouperService)
                    .findAttributesResults(ADMIN, featureStem + ":checkboxes", featureStem);
        }
    }

    @Test
    public void construction() {
        assertNotNull(groupingAttributeService);
        assertNotNull(grouperService);
    }

    @Test
    public void isGroupingPathTest() {
        GroupAttributeResults groupAttributeResults =
                groupingsTestConfiguration.getAttributeAssignmentResultsSuccessTestData();

        doReturn(groupAttributeResults)
                .when(grouperService)
                .groupAttributeResults(eq(TRIO), eq(groupPath));

        doReturn(new GroupAttributeResults())
                .when(grouperService)
                .groupAttributeResults(eq("not-an-attribute"), eq(groupPath));

        assertTrue(groupingAttributeService.isGroupingPath(groupPath));
        assertFalse(groupingAttributeService.isGroupAttribute(groupPath, "not-an-attribute"));
    }

    @Test
    public void changeGroupAttributeStatusTest() {
        AssignAttributesResults assignAttributesResults =
                groupingsTestConfiguration.assignAttributesResultsChangedTrueTestData();

        doReturn(true)
                .when(memberService)
                .isCurrentUserAdmin();

        doReturn(assignAttributesResults)
                .when(grouperService)
                .assignAttributesResults(
                        eq(ADMIN),
                        eq("group"),
                        eq("assign_attr"),
                        eq(groupPath),
                        eq("testAttribute"),
                        eq(true));

        GroupingUpdatedAttributeResult assignResult =
                groupingAttributeService.changeGroupAttributeStatus(groupPath, ADMIN, "testAttribute", true);

        assertNotNull(assignResult);

        doReturn(assignAttributesResults)
                .when(grouperService)
                .assignAttributesResults(
                        eq(ADMIN),
                        eq("group"),
                        eq("remove_attr"),
                        eq(groupPath),
                        eq("testAttribute"),
                        eq(true));

        GroupingUpdatedAttributeResult removeResult =
                groupingAttributeService.changeGroupAttributeStatus(groupPath, ADMIN, "testAttribute", false);

        assertNotNull(removeResult);

        doReturn(false)
                .when(memberService)
                .isCurrentUserAdmin();
        doReturn(false)
                .when(memberService)
                .isOwner(groupPath, ADMIN);

        assertThrows(
                AccessDeniedException.class,
                () -> groupingAttributeService.changeGroupAttributeStatus(groupPath, ADMIN, "testAttribute", true));
    }

    @Test
    public void updateDescriptionTest() {
        doReturn(true)
                .when(memberService)
                .isCurrentUserAdmin();
        doReturn(false)
                .when(memberService)
                .isOwner(groupPath, ADMIN);

        GroupingUpdateDescriptionResult expectedResult = new GroupingUpdateDescriptionResult();
        doReturn(expectedResult)
                .when(groupingsService)
                .updateGroupingDescription(eq(groupPath), eq("Valid description"));

        GroupingUpdateDescriptionResult result =
                groupingAttributeService.updateDescription(groupPath, ADMIN, "Valid description");

        assertSame(expectedResult, result);

        doReturn(false)
                .when(memberService)
                .isCurrentUserAdmin();
        doReturn(false)
                .when(memberService)
                .isOwner(groupPath, ADMIN);

        assertThrows(
                AccessDeniedException.class,
                () -> groupingAttributeService.updateDescription(groupPath, ADMIN, "Valid description"));

        doReturn(true)
                .when(memberService)
                .isCurrentUserAdmin();
        doReturn(false)
                .when(memberService)
                .isOwner(groupPath, ADMIN);

        assertThrows(
                InvalidDescriptionException.class,
                () -> groupingAttributeService.updateDescription(groupPath, ADMIN, "@invalid"));

        String longDescription = "a".repeat(1001);
        assertThrows(
                InvalidDescriptionException.class,
                () -> groupingAttributeService.updateDescription(groupPath, ADMIN, longDescription));
    }

    @Test
    public void validateAndSanitizeDescriptionTest() {
        assertEquals("Valid description",
                groupingAttributeService.validateAndSanitizeDescription("Valid description"));

        assertThrows(InvalidDescriptionException.class,
                () -> groupingAttributeService.validateAndSanitizeDescription(null));

        assertThrows(InvalidDescriptionException.class,
                () -> groupingAttributeService.validateAndSanitizeDescription(""));

        assertThrows(InvalidDescriptionException.class,
                () -> groupingAttributeService.validateAndSanitizeDescription("@invalid"));

        String longDescription = "a".repeat(1001);
        assertThrows(InvalidDescriptionException.class,
                () -> groupingAttributeService.validateAndSanitizeDescription(longDescription));

    }
    @Test
    public void assignGrouperPrivilegeTest() {
        AssignGrouperPrivilegesResult assignGrouperPrivilegesResult =
                groupingsTestConfiguration.assignGrouperPrivilegesResultsSuccessTestData();

        doReturn(assignGrouperPrivilegesResult)
                .when(grouperService)
                .assignGrouperPrivilegesResult(
                        eq(ADMIN),
                        eq(groupPath + GroupType.INCLUDE.value()),
                        eq("optin"),
                        eq("GrouperAll"),
                        eq(true),
                        eq(true));

        GroupingPrivilegeResult result =
                groupingAttributeService.assignGrouperPrivilege(
                        ADMIN,
                        "optin",
                        groupPath + GroupType.INCLUDE.value(),
                        true);

        assertNotNull(result);
        assertEquals(assignGrouperPrivilegesResult.getPrivilegeName(), result.getPrivilegeName());
    }

    @Test
    public void updateGroupingSyncDestTest() {
        doReturn(true)
                .when(memberService)
                .isCurrentUserAdmin();

        AssignAttributesResults assignAttributesResults =
                groupingsTestConfiguration.assignAttributesResultsChangedTrueTestData();

        doReturn(assignAttributesResults)
                .when(grouperService)
                .assignAttributesResults(
                        eq(ADMIN),
                        eq("group"),
                        eq("assign_attr"),
                        eq(groupPath),
                        eq("sync-destination"),
                        eq(true));

        GroupingUpdateSyncDestResult result =
                groupingAttributeService.updateGroupingSyncDest(groupPath, ADMIN, "sync-destination", true);

        assertNotNull(result);
        assertTrue(result.getUpdatedStatus());
    }
    /** Verifies a missing destination assignment skips feature cleanup but still disables the destination. */
    @Test
    public void updateGroupingSyncDestSkipsFeatureCleanupWhenDestinationAssignmentIsMissing() {
        String destination = "uh-settings:attributes:for-groups:uh-grouping:destinations:listserv";
        String destinationAssignmentId = "destination-assignment-id";

        doReturn(true).when(memberService).isCurrentUserAdmin();

        GroupAttributeResults noDestinationAssignment = mock(GroupAttributeResults.class);
        doReturn(List.of()).when(noDestinationAssignment).getGroupAttributes();
        doReturn(noDestinationAssignment)
                .when(grouperService)
                .groupAttributeResults(ADMIN, List.of(destination), groupPath);

        AssignAttributesResults disableResult =
                groupingsTestConfiguration.assignAttributesResultsChangedTrueTestData();
        doReturn(disableResult)
                .when(grouperService)
                .assignAttributesResults(
                        ADMIN, "group", "remove_attr", groupPath, destination, true);

        GroupingUpdateSyncDestResult result =
                groupingAttributeService.updateGroupingSyncDest(
                        groupPath, ADMIN, destination, false);

        assertNotNull(result);

        Mockito.verify(grouperService, Mockito.never())
                .groupAttributeResultsForAssignment(ADMIN, destinationAssignmentId);
        Mockito.verify(grouperService)
                .assignAttributesResults(
                        ADMIN, "group", "remove_attr", groupPath, destination, true);
    }

    /** Verifies a feature removal failure prevents the destination from being disabled. */
    @Test
    public void updateGroupingSyncDestDoesNotDisableDestinationWhenFeatureRemovalFails() {
        String destination = "uh-settings:attributes:for-groups:uh-grouping:destinations:listserv";
        String destinationAssignmentId = "destination-assignment-id";
        String feature = "destination-feature";

        doReturn(true).when(memberService).isCurrentUserAdmin();
        configureFeatureMetadata(destination, feature, "{}");

        GroupAttribute destinationAttribute = mock(GroupAttribute.class);
        doReturn("group").when(destinationAttribute).getAssignType();
        doReturn(destination).when(destinationAttribute).getAttributeName();
        doReturn(destinationAssignmentId).when(destinationAttribute).getAttributeAssignId();

        GroupAttributeResults destinationAssignments = mock(GroupAttributeResults.class);
        doReturn(List.of(destinationAttribute)).when(destinationAssignments).getGroupAttributes();
        doReturn(destinationAssignments)
                .when(grouperService)
                .groupAttributeResults(ADMIN, List.of(destination), groupPath);

        GroupAttribute featureAssignment = mock(GroupAttribute.class);
        doReturn("group_asgn").when(featureAssignment).getAssignType();
        doReturn(destinationAssignmentId).when(featureAssignment).getOwnerAttributeAssignId();
        doReturn(feature).when(featureAssignment).getAttributeName();

        GroupAttributeResults featureAssignments = mock(GroupAttributeResults.class);
        doReturn(List.of(featureAssignment)).when(featureAssignments).getGroupAttributes();
        doReturn(featureAssignments)
                .when(grouperService)
                .groupAttributeResultsForAssignment(ADMIN, destinationAssignmentId);

        AssignAttributesResults failedRemoval = mock(AssignAttributesResults.class);
        doReturn("FAILURE").when(failedRemoval).getResultCode();
        doReturn(failedRemoval)
                .when(grouperService)
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "remove_attr",
                        destinationAssignmentId, feature, true);

        assertThrows(
                GrouperException.class,
                () -> groupingAttributeService.updateGroupingSyncDest(
                        groupPath, ADMIN, destination, false));

        Mockito.verify(grouperService, Mockito.never())
                .assignAttributesResults(
                        ADMIN, "group", "remove_attr", groupPath, destination, true);
    }

    /** Verifies cleanup removes only group assignments owned by the destination assignment. */
    @Test
    public void updateGroupingSyncDestOnlyRemovesFeaturesOwnedByDestinationAssignment() {
        String destination = "uh-settings:attributes:for-groups:uh-grouping:destinations:listserv";
        String destinationAssignmentId = "destination-assignment-id";
        String feature = "destination-feature";
        String foreignFeature = "foreign-feature";
        String groupAttribute = "group-level-attribute";

        doReturn(true).when(memberService).isCurrentUserAdmin();
        configureFeatureMetadata(destination, feature, "{}");

        GroupAttribute destinationAttribute = mock(GroupAttribute.class);
        doReturn("group").when(destinationAttribute).getAssignType();
        doReturn(destination).when(destinationAttribute).getAttributeName();
        doReturn(destinationAssignmentId).when(destinationAttribute).getAttributeAssignId();

        GroupAttributeResults destinationAssignments = mock(GroupAttributeResults.class);
        doReturn(List.of(destinationAttribute)).when(destinationAssignments).getGroupAttributes();
        doReturn(destinationAssignments)
                .when(grouperService)
                .groupAttributeResults(ADMIN, List.of(destination), groupPath);

        GroupAttribute validFeature = mock(GroupAttribute.class);
        doReturn("group_asgn").when(validFeature).getAssignType();
        doReturn(destinationAssignmentId).when(validFeature).getOwnerAttributeAssignId();
        doReturn(feature).when(validFeature).getAttributeName();

        GroupAttribute featureOwnedByAnotherAssignment = mock(GroupAttribute.class);
        doReturn("group_asgn").when(featureOwnedByAnotherAssignment).getAssignType();
        doReturn("another-assignment-id")
                .when(featureOwnedByAnotherAssignment).getOwnerAttributeAssignId();
        doReturn(foreignFeature).when(featureOwnedByAnotherAssignment).getAttributeName();

        GroupAttribute nonFeatureAssignment = mock(GroupAttribute.class);
        doReturn("group").when(nonFeatureAssignment).getAssignType();
        doReturn(destinationAssignmentId).when(nonFeatureAssignment).getOwnerAttributeAssignId();
        doReturn(groupAttribute).when(nonFeatureAssignment).getAttributeName();

        String unrelatedChildAttribute = "unrelated-child-attribute";
        GroupAttribute nonFeatureChildAssignment = mock(GroupAttribute.class);
        doReturn("group_asgn").when(nonFeatureChildAssignment).getAssignType();
        doReturn(destinationAssignmentId).when(nonFeatureChildAssignment).getOwnerAttributeAssignId();
        doReturn(unrelatedChildAttribute).when(nonFeatureChildAssignment).getAttributeName();

        GroupAttributeResults featureAssignments = mock(GroupAttributeResults.class);
        doReturn(List.of(
                        validFeature,
                        featureOwnedByAnotherAssignment,
                        nonFeatureAssignment,
                        nonFeatureChildAssignment))
                .when(featureAssignments).getGroupAttributes();
        doReturn(featureAssignments)
                .when(grouperService)
                .groupAttributeResultsForAssignment(ADMIN, destinationAssignmentId);

        AssignAttributesResults updateResult =
                groupingsTestConfiguration.assignAttributesResultsChangedTrueTestData();
        doReturn(updateResult)
                .when(grouperService)
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "remove_attr",
                        destinationAssignmentId, feature, true);
        doReturn(updateResult)
                .when(grouperService)
                .assignAttributesResults(
                        ADMIN, "group", "remove_attr", groupPath, destination, true);

        groupingAttributeService.updateGroupingSyncDest(
                groupPath, ADMIN, destination, false);

        Mockito.verify(grouperService)
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "remove_attr",
                        destinationAssignmentId, feature, true);
        Mockito.verify(grouperService, Mockito.never())
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "remove_attr",
                        destinationAssignmentId, foreignFeature, true);
        Mockito.verify(grouperService, Mockito.never())
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "remove_attr",
                        destinationAssignmentId, groupAttribute, true);
        Mockito.verify(grouperService, Mockito.never())
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "remove_attr",
                        destinationAssignmentId, unrelatedChildAttribute, true);
    }
    /** Verifies destination cleanup can be retried after a later feature removal fails. */
    @Test
    public void updateGroupingSyncDestCanRetryAfterPartialFeatureRemoval() {
        String destination = "uh-settings:attributes:for-groups:uh-grouping:destinations:listserv";
        String destinationAssignmentId = "destination-assignment-id";
        String featureStem =
                "uh-settings:attributes:for-groups:uh-grouping:destination-features:listserv";
        String firstFeature = featureStem + ":first";
        String secondFeature = featureStem + ":second";
        String globalFeatureStem =
                "uh-settings:attributes:for-groups:uh-grouping:destination-features:all-destinations";

        doReturn(true).when(memberService).isCurrentUserAdmin();

        WsAttributeDefName firstDefinition = new WsAttributeDefName();
        firstDefinition.setName(firstFeature);
        firstDefinition.setDescription("{}");

        WsAttributeDefName secondDefinition = new WsAttributeDefName();
        secondDefinition.setName(secondFeature);
        secondDefinition.setDescription("{}");

        FindAttributesResults destinationMetadata = new FindAttributesResults(null);
        destinationMetadata.setResults(List.of(
                new AttributesResult(firstDefinition),
                new AttributesResult(secondDefinition)));

        FindAttributesResults globalMetadata = new FindAttributesResults(null);
        globalMetadata.setResults(List.of());

        doReturn(destinationMetadata)
                .when(grouperService)
                .findAttributesResults(ADMIN, featureStem + ":checkboxes", featureStem);
        doReturn(globalMetadata)
                .when(grouperService)
                .findAttributesResults(
                        ADMIN, globalFeatureStem + ":checkboxes", globalFeatureStem);

        GroupAttribute destinationAttribute = mock(GroupAttribute.class);
        doReturn("group").when(destinationAttribute).getAssignType();
        doReturn(destination).when(destinationAttribute).getAttributeName();
        doReturn(destinationAssignmentId).when(destinationAttribute).getAttributeAssignId();

        GroupAttributeResults destinationAssignments = mock(GroupAttributeResults.class);
        doReturn(List.of(destinationAttribute)).when(destinationAssignments).getGroupAttributes();
        doReturn(destinationAssignments)
                .when(grouperService)
                .groupAttributeResults(ADMIN, List.of(destination), groupPath);

        GroupAttribute firstAssignment = mock(GroupAttribute.class);
        doReturn("group_asgn").when(firstAssignment).getAssignType();
        doReturn(destinationAssignmentId).when(firstAssignment).getOwnerAttributeAssignId();
        doReturn(firstFeature).when(firstAssignment).getAttributeName();

        GroupAttribute secondAssignment = mock(GroupAttribute.class);
        doReturn("group_asgn").when(secondAssignment).getAssignType();
        doReturn(destinationAssignmentId).when(secondAssignment).getOwnerAttributeAssignId();
        doReturn(secondFeature).when(secondAssignment).getAttributeName();

        GroupAttributeResults bothAssignments = mock(GroupAttributeResults.class);
        doReturn(List.of(firstAssignment, secondAssignment))
                .when(bothAssignments).getGroupAttributes();

        GroupAttributeResults remainingAssignment = mock(GroupAttributeResults.class);
        doReturn(List.of(secondAssignment)).when(remainingAssignment).getGroupAttributes();

        doReturn(bothAssignments, remainingAssignment)
                .when(grouperService)
                .groupAttributeResultsForAssignment(ADMIN, destinationAssignmentId);

        AssignAttributesResults success =
                groupingsTestConfiguration.assignAttributesResultsChangedTrueTestData();
        AssignAttributesResults failure = mock(AssignAttributesResults.class);
        doReturn("FAILURE").when(failure).getResultCode();

        doReturn(success)
                .when(grouperService)
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "remove_attr",
                        destinationAssignmentId, firstFeature, true);
        doReturn(failure, success)
                .when(grouperService)
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "remove_attr",
                        destinationAssignmentId, secondFeature, true);
        doReturn(success)
                .when(grouperService)
                .assignAttributesResults(
                        ADMIN, "group", "remove_attr", groupPath, destination, true);

        GrouperException exception = assertThrows(
                GrouperException.class,
                () -> groupingAttributeService.updateGroupingSyncDest(
                        groupPath, ADMIN, destination, false));

        assertTrue(exception.getMessage().contains("Earlier feature removals may have succeeded"));

        Mockito.verify(grouperService, Mockito.never())
                .assignAttributesResults(
                        ADMIN, "group", "remove_attr", groupPath, destination, true);

        groupingAttributeService.updateGroupingSyncDest(
                groupPath, ADMIN, destination, false);

        InOrder inOrder = Mockito.inOrder(grouperService);
        inOrder.verify(grouperService)
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "remove_attr",
                        destinationAssignmentId, firstFeature, true);
        inOrder.verify(grouperService)
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "remove_attr",
                        destinationAssignmentId, secondFeature, true);
        inOrder.verify(grouperService)
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "remove_attr",
                        destinationAssignmentId, secondFeature, true);
        inOrder.verify(grouperService)
                .assignAttributesResults(
                        ADMIN, "group", "remove_attr", groupPath, destination, true);
    }

    /** Verifies destination features are removed before the destination itself is disabled. */
    @Test
    public void updateGroupingSyncDestRemovesFeaturesBeforeDisablingDestination() {
        String destination = "uh-settings:attributes:for-groups:uh-grouping:destinations:listserv";
        String feature = "uh-settings:attributes:for-groups:uh-grouping:destination-features:listserv:enable";
        String destinationAssignmentId = "destination-assignment-id";

        doReturn(true).when(memberService).isCurrentUserAdmin();
        configureFeatureMetadata(destination, feature, "{}");

        GroupAttribute destinationAttribute = mock(GroupAttribute.class);
        doReturn("group").when(destinationAttribute).getAssignType();
        doReturn(destination).when(destinationAttribute).getAttributeName();
        doReturn(destinationAssignmentId).when(destinationAttribute).getAttributeAssignId();

        GroupAttributeResults destinationAssignments = mock(GroupAttributeResults.class);
        doReturn(List.of(destinationAttribute)).when(destinationAssignments).getGroupAttributes();
        doReturn(destinationAssignments)
                .when(grouperService)
                .groupAttributeResults(ADMIN, List.of(destination), groupPath);

        GroupAttribute featureAssignment = mock(GroupAttribute.class);
        doReturn("group_asgn").when(featureAssignment).getAssignType();
        doReturn(destinationAssignmentId).when(featureAssignment).getOwnerAttributeAssignId();
        doReturn(feature).when(featureAssignment).getAttributeName();

        GroupAttributeResults featureAssignments = mock(GroupAttributeResults.class);
        doReturn(List.of(featureAssignment)).when(featureAssignments).getGroupAttributes();
        doReturn(featureAssignments)
                .when(grouperService)
                .groupAttributeResultsForAssignment(ADMIN, destinationAssignmentId);

        AssignAttributesResults updateResult =
                groupingsTestConfiguration.assignAttributesResultsChangedTrueTestData();
        doReturn(updateResult)
                .when(grouperService)
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "remove_attr",
                        destinationAssignmentId, feature, true);
        doReturn(updateResult)
                .when(grouperService)
                .assignAttributesResults(
                        ADMIN, "group", "remove_attr", groupPath, destination, true);

        GroupingUpdateSyncDestResult result =
                groupingAttributeService.updateGroupingSyncDest(
                        groupPath, ADMIN, destination, false);

        assertNotNull(result);

        InOrder inOrder = Mockito.inOrder(grouperService);
        inOrder.verify(grouperService)
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "remove_attr",
                        destinationAssignmentId, feature, true);
        inOrder.verify(grouperService)
                .assignAttributesResults(
                        ADMIN, "group", "remove_attr", groupPath, destination, true);
    }

    /** Verifies enabling a feature on an existing destination updates its assignment and timestamp. */
    @Test
    public void updateGroupingSyncFeatureEnablesFeatureOnExistingDestination() {
        String destination = "uh-settings:attributes:for-groups:uh-grouping:destinations:listserv";
        String feature = "uh-settings:attributes:for-groups:uh-grouping:destination-features:listserv:enable";
        String destinationAssignmentId = "destination-assignment-id";

        doReturn(true).when(memberService).isCurrentUserAdmin();
        configureFeatureMetadata(destination, feature, "{\"protected\":false}");

        GroupAttribute destinationAssignment = mock(GroupAttribute.class);
        doReturn("group").when(destinationAssignment).getAssignType();
        doReturn(destination).when(destinationAssignment).getAttributeName();
        doReturn(destinationAssignmentId).when(destinationAssignment).getAttributeAssignId();

        GroupAttributeResults destinationAssignments = mock(GroupAttributeResults.class);
        doReturn(List.of(destinationAssignment)).when(destinationAssignments).getGroupAttributes();
        doReturn(destinationAssignments)
                .when(grouperService)
                .groupAttributeResults(ADMIN, List.of(destination), groupPath);

        AssignAttributesResults assignmentResult =
                groupingsTestConfiguration.assignAttributesResultsChangedTrueTestData();
        doReturn(assignmentResult)
                .when(grouperService)
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "assign_attr", destinationAssignmentId, feature, true);

        GroupingUpdatedAttributeResult result =
                groupingAttributeService.updateGroupingSyncFeature(
                        groupPath, ADMIN, destination, feature, true);

        assertNotNull(result);
        assertEquals(assignmentResult.getResultCode(), result.getResultCode());
        Mockito.verify(timestampService).update(Mockito.argThat(timestamp ->
                "SUCCESS".equals(timestamp.getResultCode())
                        && groupPath.equals(timestamp.getGroupPath())));
    }

    /** Verifies a failed feature update does not update the grouping timestamp. */
    @Test
    public void updateGroupingSyncFeatureDoesNotTimestampWhenFeatureUpdateFails() {
        String destination = "uh-settings:attributes:for-groups:uh-grouping:destinations:listserv";
        String feature = "uh-settings:attributes:for-groups:uh-grouping:destination-features:listserv:enable";
        String destinationAssignmentId = "destination-assignment-id";

        doReturn(true).when(memberService).isCurrentUserAdmin();
        configureFeatureMetadata(destination, feature, "{\"protected\":false}");

        GroupAttribute destinationAssignment = mock(GroupAttribute.class);
        doReturn("group").when(destinationAssignment).getAssignType();
        doReturn(destination).when(destinationAssignment).getAttributeName();
        doReturn(destinationAssignmentId).when(destinationAssignment).getAttributeAssignId();

        GroupAttributeResults destinationAssignments = mock(GroupAttributeResults.class);
        doReturn(List.of(destinationAssignment)).when(destinationAssignments).getGroupAttributes();
        doReturn(destinationAssignments)
                .when(grouperService)
                .groupAttributeResults(ADMIN, List.of(destination), groupPath);

        AssignAttributesResults failedFeatureUpdate = mock(AssignAttributesResults.class);
        doReturn("FAILURE").when(failedFeatureUpdate).getResultCode();
        doReturn(List.of()).when(failedFeatureUpdate).getAttributesResults();
        doReturn(List.of()).when(failedFeatureUpdate).getAssignAttributeResults();
        doReturn(failedFeatureUpdate)
                .when(grouperService)
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "assign_attr", destinationAssignmentId, feature, true);

        GroupingUpdatedAttributeResult result =
                groupingAttributeService.updateGroupingSyncFeature(
                        groupPath, ADMIN, destination, feature, true);

        assertEquals("FAILURE", result.getResultCode());
        Mockito.verify(timestampService, Mockito.never()).update(Mockito.any());
    }

    /** Verifies disabling a non-protected feature removes it from the destination assignment. */
    @Test
    public void updateGroupingSyncFeatureRemovesFeatureFromExistingDestination() {
        String destination = "uh-settings:attributes:for-groups:uh-grouping:destinations:listserv";
        String feature = "uh-settings:attributes:for-groups:uh-grouping:destination-features:listserv:enable";
        String destinationAssignmentId = "destination-assignment-id";

        doReturn(true).when(memberService).isCurrentUserAdmin();

        WsAttributeDefName featureMetadata = new WsAttributeDefName();
        featureMetadata.setName(feature);
        featureMetadata.setDescription("{\"protected\":false}");
        FindAttributesResults metadataResults = new FindAttributesResults(null);
        metadataResults.setResults(List.of(new AttributesResult(featureMetadata)));
        doReturn(metadataResults)
                .when(grouperService)
                .findAttributesResults(ADMIN, "uh-settings:attributes:for-groups:uh-grouping:destination-features:listserv:checkboxes",
                        "uh-settings:attributes:for-groups:uh-grouping:destination-features:listserv");

        GroupAttribute destinationAssignment = mock(GroupAttribute.class);
        doReturn("group").when(destinationAssignment).getAssignType();
        doReturn(destination).when(destinationAssignment).getAttributeName();
        doReturn(destinationAssignmentId).when(destinationAssignment).getAttributeAssignId();

        GroupAttributeResults destinationAssignments = mock(GroupAttributeResults.class);
        doReturn(List.of(destinationAssignment)).when(destinationAssignments).getGroupAttributes();
        doReturn(destinationAssignments)
                .when(grouperService)
                .groupAttributeResults(ADMIN, List.of(destination), groupPath);

        AssignAttributesResults assignmentResult =
                groupingsTestConfiguration.assignAttributesResultsChangedTrueTestData();
        doReturn(assignmentResult)
                .when(grouperService)
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "remove_attr", destinationAssignmentId, feature, true);

        GroupingUpdatedAttributeResult result =
                groupingAttributeService.updateGroupingSyncFeature(
                        groupPath, ADMIN, destination, feature, false);

        assertNotNull(result);
        assertEquals(assignmentResult.getResultCode(), result.getResultCode());
    }

    /** Verifies a missing destination is assigned before its feature is enabled. */
    @Test
    public void updateGroupingSyncFeatureAssignsDestinationBeforeEnablingFeature() {
        String destination = "uh-settings:attributes:for-groups:uh-grouping:destinations:listserv";
        String feature = "uh-settings:attributes:for-groups:uh-grouping:destination-features:listserv:enable";
        String destinationAssignmentId = "destination-assignment-id";

        doReturn(true).when(memberService).isCurrentUserAdmin();
        configureFeatureMetadata(destination, feature, "{\"protected\":false}");

        GroupAttributeResults noDestinationAssignment = mock(GroupAttributeResults.class);
        doReturn(List.of()).when(noDestinationAssignment).getGroupAttributes();

        AssignAttributesResults destinationAssignResult =
                groupingsTestConfiguration.assignAttributesResultsChangedTrueTestData();
        doReturn(destinationAssignResult)
                .when(grouperService)
                .assignAttributesResults(ADMIN, "group", "assign_attr", groupPath, destination, true);

        GroupAttribute destinationAssignment = mock(GroupAttribute.class);
        doReturn("group").when(destinationAssignment).getAssignType();
        doReturn(destination).when(destinationAssignment).getAttributeName();
        doReturn(destinationAssignmentId).when(destinationAssignment).getAttributeAssignId();

        GroupAttributeResults createdDestinationAssignment = mock(GroupAttributeResults.class);
        doReturn(List.of(destinationAssignment)).when(createdDestinationAssignment).getGroupAttributes();
        doReturn(noDestinationAssignment, createdDestinationAssignment)
                .when(grouperService)
                .groupAttributeResults(ADMIN, List.of(destination), groupPath);
        AssignAttributesResults featureAssignResult =
                groupingsTestConfiguration.assignAttributesResultsChangedTrueTestData();
        doReturn(featureAssignResult)
                .when(grouperService)
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "assign_attr", destinationAssignmentId, feature, true);

        GroupingUpdatedAttributeResult result =
                groupingAttributeService.updateGroupingSyncFeature(
                        groupPath, ADMIN, destination, feature, true);

        assertNotNull(result);
        assertEquals(featureAssignResult.getResultCode(), result.getResultCode());
        InOrder inOrder = Mockito.inOrder(grouperService);
        inOrder.verify(grouperService)
                .assignAttributesResults(ADMIN, "group", "assign_attr", groupPath, destination, true);
        inOrder
                .verify(grouperService)
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "assign_attr", destinationAssignmentId, feature, true);
    }

    /** Verifies a failed destination assignment prevents the feature assignment request. */
    @Test
    public void updateGroupingSyncFeatureDoesNotAssignFeatureWhenDestinationAssignmentFails() {
        String destination = "uh-settings:attributes:for-groups:uh-grouping:destinations:listserv";
        String feature = "uh-settings:attributes:for-groups:uh-grouping:destination-features:listserv:enable";

        doReturn(true).when(memberService).isCurrentUserAdmin();
        configureFeatureMetadata(destination, feature, "{\"protected\":false}");

        GroupAttributeResults noDestinationAssignment = mock(GroupAttributeResults.class);
        doReturn(List.of()).when(noDestinationAssignment).getGroupAttributes();
        doReturn(noDestinationAssignment)
                .when(grouperService)
                .groupAttributeResults(ADMIN, List.of(destination), groupPath);

        AssignAttributesResults failedDestinationAssignment = mock(AssignAttributesResults.class);
        doReturn("FAILURE").when(failedDestinationAssignment).getResultCode();
        doReturn(failedDestinationAssignment)
                .when(grouperService)
                .assignAttributesResults(ADMIN, "group", "assign_attr", groupPath, destination, true);

        GroupingUpdatedAttributeResult result =
                groupingAttributeService.updateGroupingSyncFeature(
                        groupPath, ADMIN, destination, feature, true);

        assertNotNull(result);
        assertEquals("FAILURE", result.getResultCode());

        Mockito.verify(grouperService, Mockito.never())
                .assignAttributesToAssignmentResults(
                        eq(ADMIN), eq("group_asgn"), eq("assign_attr"),
                        Mockito.anyString(), eq(feature), eq(true));
        Mockito.verify(timestampService, Mockito.never()).update(Mockito.any());
    }
    /** Verifies the service fails if a successful destination assignment cannot be found afterward. */
    @Test
    public void updateGroupingSyncFeatureFailsWhenDestinationAssignmentIsStillMissing() {
        String destination = "uh-settings:attributes:for-groups:uh-grouping:destinations:listserv";
        String feature = "uh-settings:attributes:for-groups:uh-grouping:destination-features:listserv:enable";

        doReturn(true).when(memberService).isCurrentUserAdmin();
        configureFeatureMetadata(destination, feature, "{\"protected\":false}");

        GroupAttributeResults noDestinationAssignment = mock(GroupAttributeResults.class);
        doReturn(List.of()).when(noDestinationAssignment).getGroupAttributes();

        // The service looks up the destination before assignment and again afterward.
        doReturn(noDestinationAssignment, noDestinationAssignment)
                .when(grouperService)
                .groupAttributeResults(ADMIN, List.of(destination), groupPath);

        AssignAttributesResults successfulDestinationAssignment =
                groupingsTestConfiguration.assignAttributesResultsChangedTrueTestData();
        doReturn(successfulDestinationAssignment)
                .when(grouperService)
                .assignAttributesResults(ADMIN, "group", "assign_attr", groupPath, destination, true);

        assertThrows(
                GrouperException.class,
                () -> groupingAttributeService.updateGroupingSyncFeature(
                        groupPath, ADMIN, destination, feature, true));

        Mockito.verify(grouperService, Mockito.never())
                .assignAttributesToAssignmentResults(
                        eq(ADMIN), eq("group_asgn"), eq("assign_attr"),
                        Mockito.anyString(), eq(feature), eq(true));
    }

    /** Verifies a user without admin or grouping-owner privileges cannot update a feature. */
    @Test
    public void updateGroupingSyncFeatureRejectsUserWithoutPrivileges() {
        String destination = "uh-settings:attributes:for-groups:uh-grouping:destinations:listserv";
        String feature = "uh-settings:attributes:for-groups:uh-grouping:destination-features:listserv:enable";

        doReturn(false).when(memberService).isCurrentUserAdmin();
        doReturn(false).when(memberService).isOwner(groupPath, ADMIN);

        assertThrows(
                AccessDeniedException.class,
                () -> groupingAttributeService.updateGroupingSyncFeature(
                        groupPath, ADMIN, destination, feature, true));

        Mockito.verifyNoInteractions(grouperService);
    }

    /** Verifies an enabled protected feature cannot be disabled. */
    @Test
    public void updateGroupingSyncFeatureRejectsDisablingAnEnabledProtectedFeature() {
        String destination = "uh-settings:attributes:for-groups:uh-grouping:destinations:listserv";
        String featureStem =
                "uh-settings:attributes:for-groups:uh-grouping:destination-features:listserv";
        String feature = featureStem + ":enable";
        String destinationAssignmentId = "destination-assignment-id";

        doReturn(true).when(memberService).isCurrentUserAdmin();

        WsAttributeDefName featureMetadata = new WsAttributeDefName();
        featureMetadata.setName(feature);
        featureMetadata.setDescription("{\"protected\":true}");

        FindAttributesResults metadataResults = new FindAttributesResults(null);
        metadataResults.setResults(List.of(new AttributesResult(featureMetadata)));
        doReturn(metadataResults)
                .when(grouperService)
                .findAttributesResults(
                        ADMIN, featureStem + ":checkboxes", featureStem);

        GroupAttribute destinationAttribute = mock(GroupAttribute.class);
        doReturn("group").when(destinationAttribute).getAssignType();
        doReturn(destination).when(destinationAttribute).getAttributeName();
        doReturn(destinationAssignmentId).when(destinationAttribute).getAttributeAssignId();

        GroupAttributeResults destinationAssignments = mock(GroupAttributeResults.class);
        doReturn(List.of(destinationAttribute)).when(destinationAssignments).getGroupAttributes();
        doReturn(destinationAssignments, destinationAssignments)
                .when(grouperService)
                .groupAttributeResults(ADMIN, List.of(destination), groupPath);

        GroupAttribute enabledFeature = mock(GroupAttribute.class);
        doReturn("group_asgn").when(enabledFeature).getAssignType();
        doReturn(feature).when(enabledFeature).getAttributeName();

        GroupAttributeResults featureAssignments = mock(GroupAttributeResults.class);
        doReturn(List.of(enabledFeature)).when(featureAssignments).getGroupAttributes();
        doReturn(featureAssignments)
                .when(grouperService)
                .groupAttributeResultsForAssignment(ADMIN, destinationAssignmentId, feature);

        assertThrows(
                AccessDeniedException.class,
                () -> groupingAttributeService.updateGroupingSyncFeature(
                        groupPath, ADMIN, destination, feature, false));

        Mockito.verify(grouperService, Mockito.never())
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "remove_attr",
                        destinationAssignmentId, feature, true);
    }

    /** Verifies a protected feature may be disabled when it is not currently assigned. */
    @Test
    public void updateGroupingSyncFeatureAllowsDisablingAProtectedFeatureThatIsNotEnabled() {
        String destination = "uh-settings:attributes:for-groups:uh-grouping:destinations:listserv";
        String featureStem =
                "uh-settings:attributes:for-groups:uh-grouping:destination-features:listserv";
        String feature = featureStem + ":enable";
        String destinationAssignmentId = "destination-assignment-id";

        doReturn(true).when(memberService).isCurrentUserAdmin();

        WsAttributeDefName featureMetadata = new WsAttributeDefName();
        featureMetadata.setName(feature);
        featureMetadata.setDescription("{\"protected\":true}");

        FindAttributesResults metadataResults = new FindAttributesResults(null);
        metadataResults.setResults(List.of(new AttributesResult(featureMetadata)));
        doReturn(metadataResults)
                .when(grouperService)
                .findAttributesResults(ADMIN, featureStem + ":checkboxes", featureStem);

        GroupAttribute destinationAttribute = mock(GroupAttribute.class);
        doReturn("group").when(destinationAttribute).getAssignType();
        doReturn(destination).when(destinationAttribute).getAttributeName();
        doReturn(destinationAssignmentId).when(destinationAttribute).getAttributeAssignId();

        GroupAttributeResults destinationAssignments = mock(GroupAttributeResults.class);
        doReturn(List.of(destinationAttribute)).when(destinationAssignments).getGroupAttributes();
        doReturn(destinationAssignments, destinationAssignments)
                .when(grouperService)
                .groupAttributeResults(ADMIN, List.of(destination), groupPath);

        GroupAttributeResults noFeatureAssignment = mock(GroupAttributeResults.class);
        doReturn(List.of()).when(noFeatureAssignment).getGroupAttributes();
        doReturn(noFeatureAssignment)
                .when(grouperService)
                .groupAttributeResultsForAssignment(ADMIN, destinationAssignmentId, feature);

        AssignAttributesResults removalResult =
                groupingsTestConfiguration.assignAttributesResultsChangedTrueTestData();
        doReturn(removalResult)
                .when(grouperService)
                .assignAttributesToAssignmentResults(
                        ADMIN, "group_asgn", "remove_attr", destinationAssignmentId, feature, true);

        GroupingUpdatedAttributeResult result =
                groupingAttributeService.updateGroupingSyncFeature(
                        groupPath, ADMIN, destination, feature, false);

        assertNotNull(result);
        assertEquals(removalResult.getResultCode(), result.getResultCode());
    }

    /** Verifies enabling an unconfigured feature is rejected before any Grouper mutation. */
    @Test
    public void updateGroupingSyncFeatureRejectsEnablingAnUnconfiguredFeature() {
        String destination =
                "uh-settings:attributes:for-groups:uh-grouping:destinations:listserv";
        String featureStem =
                "uh-settings:attributes:for-groups:uh-grouping:destination-features:listserv";
        String feature = featureStem + ":not-configured";

        doReturn(true).when(memberService).isCurrentUserAdmin();
        configureNoFeatureMetadata(destination);

        assertThrows(
                AccessDeniedException.class,
                () -> groupingAttributeService.updateGroupingSyncFeature(
                        groupPath, ADMIN, destination, feature, true));

        Mockito.verify(grouperService, Mockito.never())
                .assignAttributesToAssignmentResults(
                        eq(ADMIN), eq("group_asgn"), eq("assign_attr"),
                        Mockito.anyString(), eq(feature), eq(true));
        Mockito.verify(grouperService, Mockito.never())
                .assignAttributesResults(
                        ADMIN, "group", "assign_attr", groupPath, destination, true);
    }

    /** Verifies a feature configured for another destination cannot be enabled here. */
    @Test
    public void updateGroupingSyncFeatureRejectsFeatureFromAnotherDestination() {
        String destination =
                "uh-settings:attributes:for-groups:uh-grouping:destinations:google-group";
        String configuredDestination =
                "uh-settings:attributes:for-groups:uh-grouping:destinations:listserv";
        String feature =
                "uh-settings:attributes:for-groups:uh-grouping:destination-features:listserv:enable";

        doReturn(true).when(memberService).isCurrentUserAdmin();
        configureNoFeatureMetadata(destination);
        configureFeatureMetadata(configuredDestination, feature, "{\"protected\":false}");

        assertThrows(
                AccessDeniedException.class,
                () -> groupingAttributeService.updateGroupingSyncFeature(
                        groupPath, ADMIN, destination, feature, true));

        Mockito.verify(grouperService, Mockito.never())
                .assignAttributesToAssignmentResults(
                        eq(ADMIN), eq("group_asgn"), eq("assign_attr"),
                        Mockito.anyString(), eq(feature), eq(true));
        Mockito.verify(grouperService, Mockito.never())
                .assignAttributesResults(
                        ADMIN, "group", "assign_attr", groupPath, destination, true);
    }

    /** Verifies disabling is rejected when feature metadata is missing. */
    @Test
    public void updateGroupingSyncFeatureRejectsDisablingWhenFeatureMetadataIsMissing() {
        String destination = "uh-settings:attributes:for-groups:uh-grouping:destinations:listserv";
        String feature =
                "uh-settings:attributes:for-groups:uh-grouping:destination-features:listserv:enable";

        doReturn(true).when(memberService).isCurrentUserAdmin();
        configureNoFeatureMetadata(destination);

        assertThrows(
                AccessDeniedException.class,
                () -> groupingAttributeService.updateGroupingSyncFeature(
                        groupPath, ADMIN, destination, feature, false));

        Mockito.verify(grouperService, Mockito.never())
                .assignAttributesToAssignmentResults(
                        eq(ADMIN), eq("group_asgn"), eq("remove_attr"),
                        Mockito.anyString(), eq(feature), eq(true));
    }

    /** Verifies disabling is rejected when feature metadata contains invalid JSON. */
    @Test
    public void updateGroupingSyncFeatureRejectsDisablingWhenFeatureMetadataIsInvalidJson() {
        String destination = "uh-settings:attributes:for-groups:uh-grouping:destinations:listserv";
        String featureStem =
                "uh-settings:attributes:for-groups:uh-grouping:destination-features:listserv";
        String feature = featureStem + ":enable";

        doReturn(true).when(memberService).isCurrentUserAdmin();

        WsAttributeDefName featureMetadata = new WsAttributeDefName();
        featureMetadata.setName(feature);
        featureMetadata.setDescription("not-json");

        FindAttributesResults metadataResults = new FindAttributesResults(null);
        metadataResults.setResults(List.of(new AttributesResult(featureMetadata)));
        doReturn(metadataResults)
                .when(grouperService)
                .findAttributesResults(ADMIN, featureStem + ":checkboxes", featureStem);

        assertThrows(
                AccessDeniedException.class,
                () -> groupingAttributeService.updateGroupingSyncFeature(
                        groupPath, ADMIN, destination, feature, false));
    }
    @Test
    public void updateOptAttributeTest() {
        OptRequest optInRequest = new OptRequest.Builder()
                .withOptType(OptType.IN)
                .withOptValue(true)
                .withGroupNameRoot(groupPath)
                .withPrivilegeType(PrivilegeType.IN)
                .withUid(ADMIN)
                .build();

        OptRequest optOutRequest = new OptRequest.Builder()
                .withOptType(OptType.OUT)
                .withOptValue(true)
                .withGroupNameRoot(groupPath)
                .withPrivilegeType(PrivilegeType.OUT)
                .withUid(ADMIN)
                .build();

        doReturn(true)
                .when(memberService)
                .isCurrentUserAdmin();

        AssignGrouperPrivilegesResult optInPrivResult =
                groupingsTestConfiguration.assignGrouperPrivilegesResultsSuccessTestData();
        AssignGrouperPrivilegesResult optOutPrivResult =
                groupingsTestConfiguration.assignGrouperPrivilegesResultsSuccessTestData();

        doReturn(optInPrivResult)
                .when(grouperService)
                .assignGrouperPrivilegesResult(
                        eq(ADMIN),
                        eq(optInRequest.getGroupName()),
                        eq(optInRequest.getPrivilegeType().value()),
                        eq("GrouperAll"),
                        eq(optInRequest.getOptValue()),
                        eq(true));

        doReturn(optOutPrivResult)
                .when(grouperService)
                .assignGrouperPrivilegesResult(
                        eq(ADMIN),
                        eq(optOutRequest.getGroupName()),
                        eq(optOutRequest.getPrivilegeType().value()),
                        eq("GrouperAll"),
                        eq(optOutRequest.getOptValue()),
                        eq(true));

        AssignAttributesResults assignAttributesResults =
                groupingsTestConfiguration.assignAttributesResultsChangedTrueTestData();

        doReturn(assignAttributesResults)
                .when(grouperService)
                .assignAttributesResults(
                        eq(ADMIN),
                        eq("group"),
                        eq("assign_attr"),
                        eq(groupPath),
                        eq(optInRequest.getOptId()),
                        eq(true));

        GroupingUpdateOptAttributeResult result =
                groupingAttributeService.updateOptAttribute(optInRequest, optOutRequest);

        assertNotNull(result);
        assertNotNull(result.getOptInPrivilegeResult());
        assertNotNull(result.getOptOutPrivilegeResult());
    }
}
