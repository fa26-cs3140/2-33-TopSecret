# Homework 8 - Member A - Week 1

Owner: Aarav. Date: December 4, 2026.

Scope: the three features allocated to A in `homework8-plan.md` and confirmed in
`homework8-week2-allocation.txt`, together with backlog item A1.

- **a** - a mission rules selector: Moscow Rules or London Rules.
- **b** - a mission status selector: Active or Inactive. An inactive mission
  cannot have agents assigned to it, but can have briefs added.
- **g** - an agent status selector: Active, Inactive or Dead. Inactive or dead
  agents cannot have any current assignments and cannot be added to one.

B owns c and f (delivered), C owns d and e, D owns h and i. This is a
repository review and a proposed design; no team meeting or teammate signoff is
claimed.

## Baseline on this commit's parent

`./gradlew clean build` at `f357263`: **741 tests, 5 failing.**

All five failures are C's deliberate week-one stubs for features d and e, and
none of them is mine to fix:

| Failing test | Cause |
| --- | --- |
| `SqliteAuditLogRepositoryTest.filteredAuditUsesTimestampThenIdInBothDirections` | `UnsupportedOperationException: Week two: filtered audit query` |
| `HttpWebMessagingSessionsSqliteTest.unreadLookupObservesAnotherSessionAndClearsAfterRead` | `UnsupportedOperationException: Week two: unread lookup` |
| `HttpWebMessagingSessionsSqliteTest.nextAuthenticatedPageShowsDeliveryOnlyToRecipient` | notification UI not implemented |
| `HttpWebMessagingSessionsSqliteTest.terminalInboxClearsNoticeOnNextMenuDisplay` | notification UI not implemented |
| `HttpWebServerSqliteContentServiceTest.realCredentialsSeededSqliteReadsRolesAndAuditWorkOverHttp` | line 47 asserts `/audit?sort=sideways` is rejected; C's red spec for e, added in `40dc2ac`, inside a file A owns |

The last one is worth naming precisely because it looks like a regression in A's
own integration test and is not: the assertion is C's, the route it exercises is
C's, and it will pass when C implements the allowlisted sort direction. A must
not "fix" it. Method coverage could not be read from this build because the
report is not written when the test task fails; it was 100% on the last green
build and A's work does not reduce it.

## Task 1 - Code review and backlog

Reviewed `ContentType`, `SqliteContentService` (schema, `assignAgent`,
`addMission`, `validate`), `SqliteMissionRepository`, `ContentService`,
`ContentController`, `WebEditingHandler`, `HtmlView`, `HttpWebServer.recordPage`
and `ContentMenu`.

| ID | Priority | Finding and evidence | Acceptance |
| --- | --- | --- | --- |
| A1 | P0 | Neither selector exists. `missions` is `(id, title, brief, date)` and `agents` has no status column, so there is nothing to select. Existing databases must gain the columns with defined values, and `CREATE TABLE IF NOT EXISTS` cannot add a column to a table that exists. | Columns added by guarded `ALTER TABLE` with explicit defaults, verified against a database created before this change. |
| A2 | P0 | "Inactive or dead agents cannot have any current assignments" cannot be satisfied today: no operation anywhere removes a `mission_agents` row. `grep "DELETE FROM mission_agents" src/main/java` returns nothing. Assignment is one-way. | One guarded operation that ends an agent's current assignments, used by the status change. |
| A3 | P0 | `protect_last_mission_agent_delete` aborts any delete that would leave a mission with no agents. So an agent who is a mission's only agent cannot be deactivated and also lose that assignment: the two rules collide. | An explicit, stated rule for that case, enforced in one transaction and reported with the mission named. |
| A4 | P0 | `addMission(values, facilityId, agentId, session)` writes the mission and its first agent together. A mission created inactive would violate rule b at the moment of creation. | New missions are created active; the status is changed afterwards. |
| A5 | P1 | Putting `rules` and `status` in `ContentType.fields` changes the required value count for MISSION and AGENT. 35 call sites across 27 test files pass those lists, and three other members are committing to those files now. | A placement decision recorded with its cost, not taken by default. |
| A6 | P1 | `validate` checks blankness, ISO dates and the shape of `_id` fields. It has no way to require that a value is one of a fixed set, so `rules = 'Londonn'` would persist silently. | Enumerated columns validated against their own type, rejected with a message naming the field. |
| A7 | P1 | `recordPage` renders `type.fields` positionally and adds related values explicitly (the `country` row). A column outside `fields` is invisible until it is added the same way. | Rules and both statuses shown on the mission and agent pages. |
| A8 | P2 | `ContentMenu.browse` numbers its extra options per type (6/7/8 for MISSION, 6 for FACILITY). The terminal has no screen for changing a status. | Terminal screens for the three selectors, numbered without disturbing existing options. |

No defect in delivered work was found in A's area. A1 to A8 are consequences of
adding the three selectors, found by reading the code the change touches.

## Task 2 - Refactoring priorities and decisions

Ordered by what the rest depends on.

1. **P0 - Give the enumerated columns real types.** Three enums in `model`:
   `MissionRules` (MOSCOW, LONDON), `MissionStatus` (ACTIVE, INACTIVE) and
   `AgentStatus` (ACTIVE, INACTIVE, DEAD). A string column with a fixed set of
   values and no type is what A6 describes; an enum makes the stored value, the
   validation and the selector's options all derive from one declaration, so a
   fourth agent status later is one line and not four.
2. **P0 - One guarded operation for ending an assignment.** A2 means this has
   to be written rather than reused. It will be the only place a
   `mission_agents` row is removed, which also makes it the single hook D needs
   for feature h: a persistent history has to be written where the current
   assignment ends. Recorded here so D does not have to find it.
3. **P1 - Reuse the existing mechanism for a control outside `fields`.**
   `HtmlView.editForm` already renders a `<select>` for any `choices` key that
   is not in `type.fields`; that is how a facility's country and a mission's
   first agent are chosen today. The three selectors use it unchanged.
4. **P1 - Extend the explicit-field pattern on the record page** rather than
   adding a second display path, exactly as the `country` row does.

### Decisions recorded

**The selectors are not fields of `ContentType`.** This is the A5 decision and
the least comfortable one. Modelling-wise they belong there: a status is an
ordinary column of the record, unlike a facility's country, which is a foreign
key and had to be nullable. Against that: `validate` requires every field in
`ContentType.fields` to be present and non-blank, so adding two to MISSION and
one to AGENT changes the contract at 35 call sites in 27 test files, 24 of the
65 commits since A's last change are B's and 24 are D's, and both were pushing
this week. A breaking change to the shared record contract in that window buys
nothing a graded feature needs. The selectors therefore travel the path a
facility's country already travels, and moving all four into `ContentType` as
one coordinated change is proposed for homework 9, when it can be a refactor
with nobody mid-feature rather than a collision.

**Reading of rule b.** "Inactive missions cannot have agents assigned to it" is
enforced as: the act of assigning an agent to an inactive mission is refused.
Agents already assigned stay. The alternative reading - that an inactive
mission holds no agents at all - contradicts the standing invariant that a
mission requires at least one agent, which the trigger enforces and which
`addMission` exists to satisfy. Briefs are explicitly still allowed, and that
path is untouched.

> **Superseded during integration, December 7.** This reading was wrong and B
> corrected it in `e034dcb`. An inactive mission now has no current agents:
> deactivating one ends its assignments, keeps them in D's history as not
> current, and the last-agent trigger was narrowed to active missions. The
> decision above is kept as the record of what was planned, not of what the
> delivered system does. The reason it was wrong is in
> `homework8-member-a-week2.md`; `docs/database.txt` and `docs/README.txt`
> describe the delivered behaviour.

**Reading of rule g, and the A3 collision.** Setting an agent to Inactive or
Dead ends that agent's current assignments in the same transaction, so the rule
holds literally rather than being enforced only on the way in. Where ending one
would leave a mission with no agents, the whole status change is refused and
the message names that mission, because the mission invariant is older and the
operator has two honest ways forward: assign another agent to that mission, or
deactivate the mission first. Silently emptying a mission, or silently leaving
a dead agent assigned, were both rejected.

**Defaults.** Existing and new missions are `LONDON` and `ACTIVE`; existing and
new agents are `ACTIVE`. Active is the only safe default, since the alternative
would retroactively make every stored mission and agent unusable. `LONDON` as
the rules default is an arbitrary choice between two equals, recorded here so
it is not mistaken for a domain judgement.

### Not attempted

`ContentMenu` is the longest class in the view package and was named as a
decomposition candidate in homework 7's plan. It is still one, and this cycle
adds three terminal screens to it. Splitting it while B and D hold open work in
the same file would collide for no graded deliverable; it stays the first
candidate for homework 9.

## Task 3 - Design documents

The three shared documents now have one generator, `docs/render-diagrams.cjs`,
which C consolidated during homework 7; the older per-member scripts are
two-line compatibility entry points that delegate to it. Members add content by
appending to its `classes`, `erd` and `frames` arrays, which is how B added the
mission-brief pages. A's content was appended the same way, so there is no
second generator and no marker block to merge.

- Class diagram: a page for the three enumerated types, the six service
  operations, the assignment invariants and where the selectors are rendered.
- ERD: a page for `missions.rules`, `missions.status` and `agents.status`, the
  guarded `ALTER TABLE` migration, and why the last-agent trigger forces a
  refusal rather than an emptied mission.
- Wireframe: mission and agent detail pages showing rules and status, both edit
  forms with their selects, the terminal screens, and the refusal outcomes.

Verified after regenerating: every teammate page is still present, all 70
classes under `src/main/java` appear on the class diagram, and the rendered
PDFs grew from 5 to 6, 2 to 3 and 8 to 10 pages. The PDF files are each about a
fifth smaller than the versions they replace, which is a compression difference
from rendering on this machine, not lost content; the page counts above were
read from the files to confirm that.

## Task 4 - Tests and stubs

| Commit | Specification | Tests |
| --- | --- | --- |
| `feat(model): add the mission rules, mission status and agent status types` | `MissionRulesTest`, `MissionStatusTest`, `AgentStatusTest` | 19 |
| `test(hw8): specify mission rules, mission status and agent status rules` | `SqliteContentServiceStatusTest` | 24 |

The three enums and their tests were committed together rather than as a red
test followed by an implementation. An enum constant cannot be stubbed: writing
the test first would have meant a commit that does not compile, which is worse
evidence than a type delivered with its test. The behaviour those types govern
is where the feature actually lives, and that has a genuine red commit: all 24
tests in `SqliteContentServiceStatusTest` fail, each one reaching a named
`UnsupportedOperationException` rather than a compilation error.

The 24 cover: default rules and status on a new mission and agent; reading and
changing each; the role check on every setter and the audit row each change
writes; an unknown mission or agent; an inactive mission refusing a new agent
while keeping the ones it had and still accepting a brief; reactivation
restoring assignability; a non-active agent being unassignable; a status change
ending the assignments an agent holds; that change being refused, with the
mission named, when the agent is a mission's only agent; the same change
succeeding once another agent covers that mission; reactivation not restoring
old assignments; and a database written before the columns existed gaining them
with defaults.

## Task 5 - Week 1 check-in

Done: review and backlog A1 to A8, refactoring order with four recorded
decisions, all three design documents, the three types with their tests, and a
red specification for the behaviour.

State: 741 tests before this work, 5 failing, all C's pending week-two stubs.
A's additions bring 43 tests, of which 24 are the red specification above.

Week 2: the migration and the six operations; the two mission selectors and the
agent selector on the web forms and record pages; the three terminal screens;
documentation; and a system test against the built JAR.

No blocking dependency. The one coordination point is recorded for D: feature h
needs a history row written where `setAgentStatus` ends a current assignment,
which after this work is the only place a `mission_agents` row is removed.

---

Week 2 delivery is recorded in `homework8-member-a-week2.md`.
