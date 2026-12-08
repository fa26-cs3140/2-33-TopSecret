# Homework 8 - Member A - Week 2

Owner: Aarav. Date: December 4, 2026.

Delivers features a, b and g with backlog item A1, as planned in
`homework8-member-a-week1.md`.

## What was delivered

| Requirement | Where | Backlog |
| --- | --- | --- |
| a - a mission rules selector, Moscow or London | `MissionRules`; `missions.rules` | A1, A6 |
| b - a mission status selector, Active or Inactive | `MissionStatus`; `missions.status` | A1, A6 |
| b - an inactive mission has no current agents and accepts briefs | `requireAssignable`; assignments ended on deactivation (corrected by B, see below) | A3 |
| g - an agent status selector, Active, Inactive or Dead | `AgentStatus`; `agents.status` | A1, A6 |
| g - an inactive or dead agent cannot be assigned | `requireAssignable`, and a guard in `addMission` | A4 |
| g - and holds no current assignments | `setAgentStatus` deletes the agent's `mission_agents` rows | A2 |
| Existing databases migrate | three guarded `ALTER TABLE` statements with defaults | A1 |
| Shown and changed in the web view | `recordPage` rows; `choices`/`selected`/`applySelectors` | A7 |
| Shown and changed in the terminal | missions 9 and 10, agents 6 | A8 |

## The collision in rule g, and how it is resolved

A2 and A3 together are the substance of this feature, not the columns.

"Inactive or dead agents cannot have any current assignments" could not be
satisfied by refusing new assignments alone, because the rule is about stored
state. It also could not be satisfied by simply deleting the agent's
assignments, because `protect_last_mission_agent_delete` aborts a delete that
would leave a mission with no agents, and a mission requiring at least one
agent is the older rule.

`setAgentStatus` therefore looks for a mission the agent is the sole agent of
before changing anything. If it finds one it refuses the whole change and names
that mission; otherwise it deletes the agent's assignments and writes the new
status in the same transaction. Verified against the built JAR: standing down
an agent who covers mission 12 alone is refused with

> That agent is the only agent on mission 12. Assign another agent to it, or
> make the mission inactive, before changing this agent's status.

and the agent is still Active afterwards. Once another agent covers the
mission, the same change succeeds and the mission keeps the remaining agent.

## Where my reading of rule b was wrong

Rule b was delivered as refusing only the act of assignment, leaving an
inactive mission holding the agents it already had, on the grounds that the
alternative contradicts the invariant that a mission requires at least one
agent. B corrected that on December 7 in `e034dcb`, and the correction is
right.

The refusal message above tells the operator to "assign another agent to it, or
make the mission inactive". Under what I delivered, the second half of that
advice did nothing: `onlyAgentOfMission` did not look at the mission's status,
so deactivating the mission left the agent assigned and the stand-down was
still refused. I shipped a message naming a remedy that my own code did not
honour, and I did not test the remedy - only the refusal. A test that followed
the advice the error gives would have caught it.

The delivered behaviour is now: deactivating a mission ends its assignments in
the same transaction, D's history keeps them as not current, and
`protect_last_mission_agent_delete` applies only to active missions, so the
advice works. An inactive mission still accepts briefs, which rule b requires
explicitly, and reactivating one does not restore the ended assignments.

B also closed the non-atomic window I had recorded as known, in
`9e6642b`: the record fields and the selectors now save together. My week-one
note had called that acceptable because the selectors were applied first; that
only narrowed the window rather than closing it.

## A defect found while testing the web path

The first version applied the selectors after the scalar update and let the
model's refusal propagate. Two problems, both found by the integration test
rather than by reading:

1. A refusal from the assignment rules reached the browser as **HTTP 500**. It
   is an answer for the reader with a message naming what to do, so it is now
   caught in `applySelectors` and rethrown as a validation failure: the form
   comes back with 400 and the message beside it.
2. The scalar fields were saved before the refused status change, leaving a
   half-applied edit. The selectors are now applied first, so a refused status
   leaves nothing edited. Confirmed against the JAR: after a refused change the
   agent's status is unchanged and so are its fields.

## Decisions carried out as recorded

The three columns stayed outside `ContentType.fields`, for the reason given in
week one: every field named there is required non-blank and part of the value
list callers pass, so adding them would have changed that contract at 35 call
sites in 27 test files while three other members were committing. They travel
the path a facility's country travels. Moving all four into `ContentType`
remains proposed for homework 9.

One consequence is worth naming, because it is the cost of that decision. The
record and menu paths now read two extra values when showing a mission and one
when showing an agent, so three existing tests that mock the service had to
stub those reads: `HttpWebServerTest.missionDetailShowsItsRelationshipsAndAnAdminEditLink`
and two mission reads in `ContentMenuTest`. No assertion was weakened; two of
them gained assertions on the new rows. Had the columns been fields of
`ContentType`, there would be one call instead of three, and that is the
strongest argument for the homework 9 refactor.

The selectors are offered when editing, not when creating. A new mission is
London and Active and a new agent Active. The generic create path returns no
identifier, so a value chosen at creation could not be applied without either
changing that shared signature or looking the new row up afterwards, which
would be a race. The week-one wireframe claimed otherwise; that sentence was
corrected rather than left to mislead.

## Validation

- Full suite: **795 tests, 5 failing.** The five are C's pending week-two stubs
  for features d and e, unchanged from the 741-test baseline before this work,
  and listed individually in `homework8-member-a-week1.md`. None is A's, and
  none was touched.
- Method coverage: **zero missed methods and zero missed classes**, 476 methods
  across 64 classes, computed project-wide from the JaCoCo XML. Two lambdas in
  `applySelectors` were uncovered on the first pass, because only a bogus
  `rules` value had been tested and not a bogus status on either type; both are
  covered now.
- A's additions: 54 tests across `MissionRulesTest`, `MissionStatusTest`,
  `AgentStatusTest`, `SqliteContentServiceStatusTest`, `ContentMenuTest` and
  the two HTTP tests.

### System test against the built JAR

From a directory holding only the JAR and the four seed files.

- Reading a mission prints `Rules: London Rules` and `Status: Active`; the
  missions menu offers 9 and 10 and the agents menu offers 6.
- Setting mission 1 to Moscow and Inactive reported both changes and read back
  as `Rules: Moscow Rules`, `Status: Inactive`.
- Assigning an agent to that mission was refused: "That mission is inactive and
  cannot take on another agent."
- Standing an agent down was refused and named the mission; assigning a second
  agent first, then repeating it, succeeded and the mission kept the other
  agent.
- Web: the mission detail shows `rules` and `status` rows by label; the edit
  form renders both selects with `value="LONDON" selected` and
  `value="ACTIVE" selected`; changing them returned 303 and the detail then
  read Moscow Rules and Inactive.
- `rules=BERLIN` returned 400 with "Choose a value for rules." beside the form.
- An agent's status shows and preselects the same way; the refused stand-down
  returned 400 with the message, and the status was still Active afterwards.
- The test server was stopped and port 3002 released.

## For D

`setAgentStatus` is now the only place a `mission_agents` row is removed.
Feature h needs its history row written there, or a history will lose every
assignment that ended because an agent was stood down. Nothing else in
`src/main/java` deletes from that table.

## Outstanding

Nothing from A's three features. The homework 9 candidates recorded above are
moving the four enumerated and relationship columns into `ContentType`, and
decomposing `ContentMenu`.
