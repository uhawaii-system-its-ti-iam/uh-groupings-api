package edu.hawaii.its.api.service;

import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

import jakarta.annotation.PostConstruct;

import edu.hawaii.its.api.exception.GrouperException;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.owasp.html.PolicyFactory;
import org.owasp.html.Sanitizers;
import edu.hawaii.its.api.exception.AccessDeniedException;
import edu.hawaii.its.api.exception.InvalidDescriptionException;
import edu.hawaii.its.api.groupings.GroupingPrivilegeResult;
import edu.hawaii.its.api.groupings.GroupingUpdateDescriptionResult;
import edu.hawaii.its.api.groupings.GroupingUpdateOptAttributeResult;
import edu.hawaii.its.api.groupings.GroupingUpdateSyncDestResult;
import edu.hawaii.its.api.groupings.GroupingUpdatedAttributeResult;
import edu.hawaii.its.api.groupings.GroupingResult;
import edu.hawaii.its.api.groupings.GroupingSyncDestinationFeature;
import edu.hawaii.its.api.util.JsonUtil;
import edu.hawaii.its.api.type.OptRequest;
import edu.hawaii.its.api.wrapper.AssignAttributesResults;
import edu.hawaii.its.api.wrapper.AssignGrouperPrivilegesResult;
import edu.hawaii.its.api.wrapper.GroupAttributeResults;
import edu.hawaii.its.api.wrapper.AttributesResult;
import edu.hawaii.its.api.wrapper.FindAttributesResults;
import edu.hawaii.its.api.wrapper.GroupAttribute;

@Service
public class GroupingAttributeService {

    @Value("${groupings.api.assign_type_group}")
    private String ASSIGN_TYPE_GROUP;

    @Value("${groupings.api.operation_assign_attribute}")
    private String OPERATION_ASSIGN_ATTRIBUTE;

    @Value("${groupings.api.operation_remove_attribute}")
    private String OPERATION_REMOVE_ATTRIBUTE;

    @Value("${groupings.api.every_entity}")
    private String EVERY_ENTITY;

    @Value("${groupings.api.success}")
    private String SUCCESS;

    @Value("${groupings.api.failure}")
    private String FAILURE;

    @Value("${groupings.api.trio}")
    private String TRIO;

    private static final Log logger = LogFactory.getLog(GroupingAttributeService.class);

    private final PolicyFactory policy = Sanitizers.FORMATTING;

    private final GrouperService grouperService;

    private final MemberService memberService;

    private final GroupingsService groupingsService;

    private final UpdateTimestampService timestampService;

    @Value("${groupings.api.validation.description.maxlength}")
    private int DESCRIPTION_MAX_LENGTH;

    @Value("${groupings.api.validation.description.regex}")
    private String DESCRIPTION_REGEX;

    private static Pattern DESCRIPTION_PATTERN;

    public GroupingAttributeService(GrouperService grouperService,
            MemberService memberService,
            GroupingsService groupingsService,
            UpdateTimestampService timestampService) {
        this.grouperService = grouperService;
        this.memberService = memberService;
        this.groupingsService = groupingsService;
        this.timestampService = timestampService;
    }

    @PostConstruct
    public void init() {
        DESCRIPTION_PATTERN = Pattern.compile(DESCRIPTION_REGEX);
    }

    /**
    * Checks if a group at path has TRIO attribute.
    */
    public boolean isGroupingPath(String path) {
        return isGroupAttribute(path, TRIO);
    }

    /**
     * Turns the attribute on or off in a group.
     * OPT_IN, OPT_OUT, and sync destinations are allowed.
     */
    public GroupingUpdatedAttributeResult changeGroupAttributeStatus(String groupPath, String ownerUhIdentifier,
                                                                      String attributeName, boolean turnAttributeOn) {
        logger.info(String.format("changeGroupAttributeStatus; groupPath: %s; ownerUhIdentifier: %s; attributeName: %s, turnAttributeOn: %s",
                groupPath, ownerUhIdentifier, attributeName, turnAttributeOn));
        checkPrivileges(groupPath, ownerUhIdentifier);
        if (turnAttributeOn) {
            return assignAttribute(ownerUhIdentifier, attributeName, groupPath);
        }
        return removeAttribute(ownerUhIdentifier, attributeName, groupPath);
    }
    // Check if attribute is on.
    public boolean isGroupAttribute(String groupPath, String attributeName) {
        try {
            GroupAttributeResults groupAttributes = grouperService.groupAttributeResults(attributeName, groupPath);
            return groupAttributes.getGroupAttributes().stream()
                    .anyMatch(groupAttribute -> groupAttribute.getAttributeName().equals(attributeName));
        } catch (GrouperException e) {
            logger.error("Failed to get group attribute results from GrouperClient for path: " + groupPath, e);
            return false;
        }
    }
    public GroupingUpdatedAttributeResult assignAttribute(String currentUser, String attributeName, String groupingPath) {
        return updateAttribute(currentUser, attributeName, OPERATION_ASSIGN_ATTRIBUTE, groupingPath);
    }

    public GroupingUpdatedAttributeResult removeAttribute(String currentUser, String attributeName, String groupingPath) {
        return updateAttribute(currentUser, attributeName, OPERATION_REMOVE_ATTRIBUTE, groupingPath);
    }

    public GroupingUpdatedAttributeResult updateAttribute(String currentUser, String attributeName, String assignOperation, String groupingPath) {
        AssignAttributesResults assignAttributesResults = grouperService.assignAttributesResults(
                currentUser, ASSIGN_TYPE_GROUP, assignOperation, groupingPath, attributeName, true);
        GroupingUpdatedAttributeResult result = new GroupingUpdatedAttributeResult(assignAttributesResults);
        if(grouperService instanceof GrouperApiService) {
            timestampService.update(result);
        }
        return result;
    }

    /**
     * Helper - changeOptStatus
     */
    public GroupingPrivilegeResult assignGrouperPrivilege(String currentUser, String privilegeName, String groupName, boolean isSet) {
        AssignGrouperPrivilegesResult assignGrouperPrivilegesResult =
                grouperService.assignGrouperPrivilegesResult(currentUser, groupName, privilegeName, EVERY_ENTITY, isSet, true);
        if (assignGrouperPrivilegesResult.getResultCode().startsWith(FAILURE)) {
            throw new AccessDeniedException(assignGrouperPrivilegesResult.getResultCode());
        }
        return new GroupingPrivilegeResult(assignGrouperPrivilegesResult);
    }

    /**
     * Updates a Group's description, then passes the Group object to GrouperFactoryService to be saved in Grouper.
     */
    public GroupingUpdateDescriptionResult updateDescription(String groupPath, String ownerUid,
            String description) {
        logger.info(String.format("updateDescription; groupPath: %s; ownerUid: %s;",
                groupPath, ownerUid));

        // Check specific grouping ownership (Grouper) OR general admin role (JWT)
        // Note: ownerUid is the currentUser from the controller
        if (!memberService.isOwner(groupPath, ownerUid) && !memberService.isCurrentUserAdmin()) {
            throw new AccessDeniedException();
        }
        try {
            String sanitizedDescription = validateAndSanitizeDescription(description);
            return groupingsService.updateGroupingDescription(groupPath, sanitizedDescription);
        } catch (InvalidDescriptionException e) {
            logger.warn(String.format("Malformed description rejected from user: %s;", ownerUid));
            throw e;
        }
    }

    public String validateAndSanitizeDescription(String description) {
        if (description == null || description.isEmpty()) {
            throw new InvalidDescriptionException("Description cannot be null or empty.");
        }
        if (description.length() > DESCRIPTION_MAX_LENGTH) {
            throw new InvalidDescriptionException("Description length is too long.");
        }
        if (!DESCRIPTION_PATTERN.matcher(description).matches()) {
            throw new InvalidDescriptionException("Description contains invalid characters.");
        }
        return policy.sanitize(description);
    }

    //TODO: Move both checkPrivileges helper methods to the Governor class once it's built

    /**
     * Helper - changeOptStatus, changeGroupAttributeStatus
     */
    private void checkPrivileges(String groupingPath, String ownerIdentifier) {
        // ownerIdentifier is the current user at all current call sites, so use the JWT-backed
        // admin check (isCurrentUserAdmin) and a Grouper-backed grouping-specific ownership check.
        if (!memberService.isCurrentUserAdmin()
                && !memberService.isOwner(groupingPath, ownerIdentifier)) {
            throw new AccessDeniedException();
        }
    }
    /**
     * Updates a Grouping's sync destination feature, then passes the Group object to GrouperFactoryService to be saved in Grouper.
     */
    public GroupingUpdateSyncDestResult updateGroupingSyncDest(String groupPath, String currentUser, String id, boolean status) {
        if (!status) {
            checkPrivileges(groupPath, currentUser);
            removeSyncDestinationFeatures(groupPath, currentUser, id);
        }

        GroupingUpdatedAttributeResult updatedAttributeResult =
                changeGroupAttributeStatus(groupPath, currentUser, id, status);
        return new GroupingUpdateSyncDestResult(updatedAttributeResult);
    }
    /**
     * Helper method to removes all features from a destination assignment on a grouping.
     */
    private void removeSyncDestinationFeatures(
            String groupPath,
            String currentUser,
            String destinationName) {
        String destinationAssignmentId =
                findDestinationAssignmentId(groupPath, currentUser, destinationName);

        if (destinationAssignmentId.isEmpty()) {
            return;
        }

        Set<String> configuredFeatureNames = findConfiguredDestinationFeatureNames(
                currentUser, destinationName);

        List<GroupAttribute> featureAssignments =
                grouperService.groupAttributeResultsForAssignment(
                                currentUser, destinationAssignmentId)
                        .getGroupAttributes();

        for (GroupAttribute featureAssignment : featureAssignments) {
            if (!"group_asgn".equals(featureAssignment.getAssignType())
                    || !destinationAssignmentId.equals(featureAssignment.getOwnerAttributeAssignId())
                    || !configuredFeatureNames.contains(featureAssignment.getAttributeName())) {
                continue;
            }

            AssignAttributesResults removalResult =
                    grouperService.assignAttributesToAssignmentResults(
                            currentUser,
                            "group_asgn",
                            OPERATION_REMOVE_ATTRIBUTE,
                            destinationAssignmentId,
                            featureAssignment.getAttributeName(),
                            true);

            if (!SUCCESS.equals(removalResult.getResultCode())) {
                throw new GrouperException(
                        "Unable to remove destination feature: "
                                + featureAssignment.getAttributeName()
                                + ". Earlier feature removals may have succeeded: retry disabling "
                                + "the destination to remove any remaining configured features.");
            }
        }
    }

    /**
     * Finds the configured feature attribute names for a destination and all destinations.
     */
    private Set<String> findConfiguredDestinationFeatureNames(
            String currentUser,
            String destinationName) {
        if (destinationName == null || destinationName.isBlank()
                || !destinationName.contains(":")) {
            throw new GrouperException("Unable to identify sync destination features.");
        }

        String destinationKey = destinationName.substring(destinationName.lastIndexOf(':') + 1);
        String featureBase = "uh-settings:attributes:for-groups:uh-grouping:destination-features:";
        List<String> featureStems = List.of(
                featureBase + destinationKey,
                featureBase + "all-destinations");
        Set<String> featureNames = new HashSet<>();

        try {
            for (String featureStem : featureStems) {
                FindAttributesResults metadataResults = grouperService.findAttributesResults(
                        currentUser,
                        featureStem + ":checkboxes",
                        featureStem);
                if (metadataResults == null || metadataResults.getResults() == null) {
                    throw new GrouperException("Unable to read configured sync destination features.");
                }

                metadataResults.getResults().stream()
                        .filter(result -> result != null && result.getName() != null)
                        .map(AttributesResult::getName)
                        .forEach(featureNames::add);
            }
        } catch (RuntimeException e) {
            if (e instanceof GrouperException) {
                throw e;
            }
            throw new GrouperException("Unable to read configured sync destination features.");
        }

        return featureNames;
    }
    /**
     * Updates a Grouping's sync destination feature, then passes the Group object to GrouperFactoryService to be saved in Grouper.
     */

    public GroupingUpdatedAttributeResult updateGroupingSyncFeature(
            String groupPath,
            String currentUser,
            String destinationName,
            String featureName,
            boolean enabled) {
        validateGroupingSyncFeatureUpdate(
                groupPath, currentUser, destinationName, featureName, enabled);

        String destinationAssignmentId =
                findDestinationAssignmentId(groupPath, currentUser, destinationName);

        if (enabled && destinationAssignmentId.isEmpty()) {
            GroupingUpdatedAttributeResult destinationResult =
                    assignAttribute(currentUser, destinationName, groupPath);

            if (!SUCCESS.equals(destinationResult.getResultCode())) {
                return destinationResult;
            }

            destinationAssignmentId =
                    findDestinationAssignmentId(groupPath, currentUser, destinationName);
        }

        if (destinationAssignmentId.isEmpty()) {
            throw new GrouperException("Cannot update a feature without its destination assignment.");
        }

        String operation = enabled ? OPERATION_ASSIGN_ATTRIBUTE : OPERATION_REMOVE_ATTRIBUTE;
        AssignAttributesResults assignmentResult =
                grouperService.assignAttributesToAssignmentResults(
                        currentUser,
                        "group_asgn",
                        operation,
                        destinationAssignmentId,
                        featureName,
                        true);

        GroupingUpdatedAttributeResult result =
                new GroupingUpdatedAttributeResult(assignmentResult);

        if (SUCCESS.equals(result.getResultCode())) {
            timestampService.update(new GroupingResult() {
                @Override
                public String getResultCode() {
                    return result.getResultCode();
                }

                @Override
                public String getGroupPath() {
                    return groupPath;
                }
            });
        }

        return result;
    }

    /**
     * Helper method that finds the assignment ID for a destination assignment on a grouping.
     */
    private String findDestinationAssignmentId(
            String groupPath,
            String currentUser,
            String destinationName) {
        return grouperService.groupAttributeResults(
                        currentUser, List.of(destinationName), groupPath)
                .getGroupAttributes().stream()
                .filter(attribute -> "group".equals(attribute.getAssignType()))
                .filter(attribute -> destinationName.equals(attribute.getAttributeName()))
                .map(attribute -> attribute.getAttributeAssignId())
                .findFirst()
                .orElse("");
    }

    /**
     * Checks privileges and protected-feature rules before a sync destination feature is changed.
     */
    public void validateGroupingSyncFeatureUpdate(
            String groupPath,
            String currentUser,
            String destinationName,
            String featureName,
            boolean requestedEnabled) {
        checkPrivileges(groupPath, currentUser);
        ensureFeatureIsConfiguredForDestination(currentUser, destinationName, featureName);
        ensureFeatureCanBeDisabled(
                groupPath, currentUser, destinationName, featureName, requestedEnabled);
    }

    /**
     * Ensures the requested feature is configured for this destination or for all destinations.
     */
    private void ensureFeatureIsConfiguredForDestination(
            String currentUser,
            String destinationName,
            String featureName) {
        if (destinationName == null || destinationName.isBlank()
                || featureName == null || featureName.isBlank()
                || !destinationName.contains(":")) {
            throw new AccessDeniedException("Feature is not configured for this destination.");
        }

        String destinationKey = destinationName.substring(destinationName.lastIndexOf(':') + 1);
        String featureBase = "uh-settings:attributes:for-groups:uh-grouping:destination-features:";
        List<String> featureStems = List.of(
                featureBase + destinationKey,
                featureBase + "all-destinations");

        try {
            for (String featureStem : featureStems) {
                FindAttributesResults metadataResults = grouperService.findAttributesResults(
                        currentUser,
                        featureStem + ":checkboxes",
                        featureStem);

                if (metadataResults == null || metadataResults.getResults() == null) {
                    continue;
                }

                boolean configured = metadataResults.getResults().stream()
                        .filter(result -> result != null && featureName.equals(result.getName()))
                        .anyMatch(result -> {
                            GroupingSyncDestinationFeature metadata = JsonUtil.asObject(
                                    result.getDescription(), GroupingSyncDestinationFeature.class);
                            return metadata != null && !Boolean.TRUE.equals(metadata.getHidden());
                        });

                if (configured) {
                    return;
                }
            }
        } catch (RuntimeException e) {
            throw new AccessDeniedException(
                    "Feature metadata is unavailable; refusing to update the feature.", e);
        }

        throw new AccessDeniedException("Feature is not configured for this destination.");
    }

    /**
     * Prevents disabling a feature that is protected and currently enabled on the destination.
     */
    private void ensureFeatureCanBeDisabled(
            String groupPath,
            String currentUser,
            String destinationName,
            String featureName,
            boolean requestedEnabled) {
        // Enabling a feature is allowed by this protection check.
        if (requestedEnabled) {
            return;
        }
        String featureStem = featureName.substring(0, featureName.lastIndexOf(':'));

        FindAttributesResults metadataResults = grouperService.findAttributesResults(
                currentUser,
                featureStem + ":checkboxes",
                featureStem);

        AttributesResult featureMetadataResult = metadataResults.getResults().stream()
                .filter(result -> featureName.equals(result.getName()))
                .findFirst()
                .orElseThrow(() -> new AccessDeniedException(
                        "Feature metadata is unavailable; refusing to disable the feature."));

        GroupingSyncDestinationFeature featureMetadata =
                JsonUtil.asObject(
                        featureMetadataResult.getDescription(),
                        GroupingSyncDestinationFeature.class);

        if (featureMetadata == null) {
            throw new AccessDeniedException(
                    "Feature metadata is invalid; refusing to disable the feature.");
        }

        if (!Boolean.TRUE.equals(featureMetadata.getProtectedFeature())) {
            return;
        }

        GroupAttributeResults destinationAssignments = grouperService.groupAttributeResults(
                currentUser,
                List.of(destinationName),
                groupPath);

        String destinationAssignmentId = destinationAssignments.getGroupAttributes().stream()
                .filter(attribute -> "group".equals(attribute.getAssignType()))
                .filter(attribute -> destinationName.equals(attribute.getAttributeName()))
                .map(attribute -> attribute.getAttributeAssignId())
                .findFirst()
                .orElse("");

        boolean featureIsEnabled = !destinationAssignmentId.isEmpty()
                && grouperService.groupAttributeResultsForAssignment(
                        currentUser, destinationAssignmentId, featureName)
                .getGroupAttributes().stream()
                .anyMatch(attribute ->
                        "group_asgn".equals(attribute.getAssignType())
                                && featureName.equals(attribute.getAttributeName()));

        if (featureIsEnabled) {
            throw new AccessDeniedException("An enabled protected feature cannot be disabled.");
        }
    }

    /**
     * Turn the ability for users to opt-in/opt-out to a grouping on or off.
     */
    public GroupingUpdateOptAttributeResult updateOptAttribute(OptRequest optInRequest, OptRequest optOutRequest) {

        checkPrivileges(optInRequest.getGroupNameRoot(), optInRequest.getUid());

        GroupingPrivilegeResult groupingPrivilegeOptInResult = assignGrouperPrivilege(
                optInRequest.getUid(),
                optInRequest.getPrivilegeType().value(),
                optInRequest.getGroupName(),
                optInRequest.getOptValue());

        GroupingPrivilegeResult groupingPrivilegeOptOutResult = assignGrouperPrivilege(
                optOutRequest.getUid(),
                optOutRequest.getPrivilegeType().value(),
                optOutRequest.getGroupName(),
                optOutRequest.getOptValue());

        GroupingUpdatedAttributeResult groupingUpdatedAttributeResult = changeGroupAttributeStatus(optInRequest.getGroupNameRoot(),
                optInRequest.getUid(),
                optInRequest.getOptId(),
                optInRequest.getOptValue());

        return new GroupingUpdateOptAttributeResult(groupingUpdatedAttributeResult, groupingPrivilegeOptInResult,
                groupingPrivilegeOptOutResult);
    }
}
