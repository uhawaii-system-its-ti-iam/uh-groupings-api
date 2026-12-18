# UH Groupings API — Agent Notes

Keep this file focused on external Grouper and domain rules that are not obvious from the code. Background comes from
the **UH Groupings Design 2.x** document; where it and the code differ, the code is noted.

## Grouper model invariants

- A grouping is a composite group defined as `basis+include` complement `exclude`, so **effective members =
  (basis + include) - exclude**. The basis may be empty, a group of groups, or a composite expression (whose parts live
  in a `basis` subfolder). Never put individual people directly in the basis; individuals go in `:include`.
- `uh-settings:attributes:for-groups:uh-grouping:is-trio` marks a group as a grouping (`groupings.api.trio`,
  `GroupingAttributeService.isGroupingPath`); a folder location alone doesn't make a group a grouping.
- Every grouping's `:owners` subgroup is itself a member of `uh-settings:groupingOwners`, which is why
  `MemberService.isOwner(uhIdentifier)` can answer "owns any grouping" with one membership check on that group.
- `:owners` can list people and groups. A grouping listed there is an owner-grouping whose members inherit ownership
  (`GroupingsService.ownerGroupingPaths` finds them by their membership in a path ending in `:owners`).
- The design requires a grouping to always keep at least one owner. The code enforces at least one **direct** owner:
  `UpdateMemberService.removeOwnerships` throws `DirectOwnerRemovedException` otherwise.
- The description is on the grouping's composite group. The design limits it to 98 characters because it doubles as
  the LISTSERV list header (lines are capped at 100 characters, including a `* ` prefix); the API currently accepts up
  to 1,000 (`groupings.api.validation.description.maxlength`). Check destination requirements before changing either.
- Grouper access for the UI's roles: admins are people in `uh-settings:groupingAdmins`; application accounts are in
  `uh-settings:groupingApps`; both are members of `uh-settings:groupingSuperusers`, which holds the privileges. Apps
  act as the user (`assignActAsSubject`, e.g. `GetMembersCommand.owner`) to preserve a true audit trail, so a Grouper
  call made as the user is limited by that user's own Grouper privileges.

## Grouper attributes and privilege coupling

- Opt-in/out are an attribute **plus** `GrouperAll` (`groupings.api.every_entity`) privileges, which must stay in
  sync. Setting `anyone-can:opt-in` grants `optin` on `:include` and `optout` on `:exclude`; setting
  `anyone-can:opt-out` grants `optout` on `:include` and `optin` on `:exclude`. Clearing revokes the same privileges.
  `OptRequest.Builder.build` derives the subgroup from this pairing.
- A self opt-in/out moves the member and then assigns `for-memberships:uh-grouping:self-opted` to that immediate
  membership in `:include` or `:exclude` (`UpdateMemberService.optIn`/`optOut`); it is not a grouping attribute.
- `anyone-can:see-it-exists` is redundant (Grouper gives `GrouperAll` view on every group); `see-its-members` is not
  implemented.
- Each sync destination is an attribute name under `uh-grouping:destinations`, assigned to the grouping composite. Its
  attribute description holds JSON (`description`, `tooltip`, `hidden`; `hidden` destinations are not shown to admins
  or owners). The design's placeholder `${grouping-name}` is implemented as `${srhfgs}`, replaced by the grouping's
  extension (`GroupingOwnerService.createGroupingSyncDestinationList`).
- Destination features (e.g. `destination-features:entra-m365:enable-team`) are assigned to the destination's
  attribute assignment, not to the group: assign the destination first, then the feature on that assignment. When
  reading, `group_asgn` assignments point back to the group's assignment via `ownerAttributeAssignId`. The API doesn't
  handle features yet.
- `last-modified:yyyymmddThhmm` should be set on each subgroup that changed, even when Grouper reports partial success
  (`PROBLEM_WITH_ASSIGNMENT` with some successes). Owner changes also set it on the grouping composite; include/exclude
  changes don't need to. `UpdateTimestampService` follows the owners rule but only updates when the result code is
  exactly `SUCCESS`, so partial successes are currently not timestamped.
- Deleting a grouping only clears its destinations, unsets `is-trio` and sets `purge-grouping`; a backend process does
  the actual purge. Creating, deleting and purging groupings are not API operations.

## Grouper WS behaviors to account for

- Subject attributes come back as an unlabeled `attributeValues` array whose order is given by the response's top-level
  `subjectAttributeNames`. `Subject` reads them by index (0 = uid, 2 = sn, 3 = givenName), which relies on
  `includeSubjectDetail(true)` and Grouper's configured default
  `ws.subject.result.detail.attribute.names = uid, cn, sn, givenName`. The design warns this default differs between
  environments (prod: `name, description`; test: `uid, cn, sn, givenName`) and can change when Grouper is
  reconfigured. Attributes named with `addSubjectAttribute` come first, in request order, and the defaults are appended
  after them, skipping any already named. Match by attribute name in new code.
- Use `getMembersLite` without details when only UH numbers are needed; with details on, a member that is a group has
  its path only in `name`.
- `GetAttributeAssignments` accepts at most 99 groups per request. The Java client enforces this; the raw WS silently
  returns results for fewer groups. `GrouperApiService.groupAttributeResults(…, List<String> groupPaths)` is not
  batched, so callers must keep the list under 100.
- A request may hold fewer than 20,000 subject lookups (`INVALID_QUERY` otherwise); `BatchExecutor` keeps bulk requests
  well below this.
- A person can have no name or username (e.g. an orphaned UH number with no LDAP entry, or staff who never needed a UH
  username). Keep and return such members by UH number; don't drop them for missing display attributes.
- A connection can fail after Grouper has applied a mutation. Enable command retries only for repeat-safe operations
  (reads, explicit member adds/removes and fixed-value updates). A group reset is unsafe to repeat because it can
  erase members added between attempts. Retry transient transport failures (e.g. broken pipes, connection resets,
  timeouts); definitive Grouper error replies end the command. `BatchExecutor` owns its own retry budget and calls
  `ExecutorService.executeOnce` to avoid multiplying attempts. It can also resend a batch whose only failed members
  have Grouper's `EXCEPTION` result. Successful batches stay applied when a later batch fails.
- Grouper replaces the timestamp value by deleting and inserting a row. Concurrent writes can fail its optimistic
  lock check (`StaleObjectStateException` / `OptimisticLockException`, returned as `INVALID_QUERY`). Timestamp writes
  are serialized per group within an API instance and retry optimistic-lock conflicts with jitter across instances.
  Old duplicate values or assignments are repaired by removing and reassigning the timestamp. A failed timestamp
  update must not fail the original operation that already succeeded.

## Connection failure handling

- A broken pipe while calling Grouper and a broken pipe while writing to a disconnected servlet client need
  different handling. `ClientDisconnectResolver` handles servlet disconnects with a warning and no email or second
  response. A `GrouperException` belongs to the outbound failure path, even if its cause is a broken pipe.
- Outbound Grouper failures that reach `ErrorControllerAdvice` return HTTP 503 (`BACKEND_UNAVAILABLE`) and are
  reported in a 60-second digest per API instance. A job failure is recorded when it finishes, so polling that
  same failed job must not count it again. Recovered retries only produce warnings. The digest includes a
  size-limited representative API stack trace with exception types and frames.
