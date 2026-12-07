# Homework 8 - Member D - Week 2
Owner: Jack. Features: h (agent mission history) and i (portrait upload). Backlog items D1-D4 are in homework8-member-d-week1.md.

## What was built
| ID | Result | Where |
| D1 | Persistent assignment history | `agent_mission_history` table; `AssignmentRecord`; `ContentService.missionHistoryFor`; written inside `assignAgent`, `addMission` and `setAgentStatus` transactions; backfilled at startup |
| D2 | Portrait upload, storage and display (web only) | `PortraitStore`, `WebMultipartData`, `WebPortraitHandler`, `agents.portrait`, `HtmlView.portraitForm`, image on the agent record, CSP `img-src 'self'` |
| D3 | CSRF in one reusable class | `WebCsrf` (per-session HMAC); used by the portrait handler. `WebEditingHandler` and `WebMessageHandler` keep their own copies by team agreement, so Aarav's, Mateo's and Rohan's code was not changed |
| D4 | One history format | `ContentText.history`, used by `ContentMenu` and `HttpWebServer` |

## Rules and decisions
- `mission_agents` stays the current assignments. History is a separate table, so making an agent inactive or dead no longer loses past assignments.
- A mission appears once per assignment. Assigning an agent already on a mission adds no history row.
- Deleting an agent or a mission deletes its history (`ON DELETE CASCADE`).
- Portraits accept PNG and JPEG only, at most 2 MB, decided by the file's first bytes. The browser's file name and content type are never used.
- Files are stored as `data/portraits/<uuid>.png|jpg`; `agents.portrait` holds only that name. A name is matched against a strict pattern before any file is opened, so a changed database value cannot reach outside the folder.
- Replacing a portrait writes the new file, records it, then deletes the old file. If recording fails the new file is deleted.
- Only an administrator can open the form or upload; the model, controller and handler each check it, and the upload needs the session CSRF token and exactly the fields `csrf`, `agent_id` and `portrait`.
- No JavaScript. The content policy gained `img-src 'self'` and nothing else.

## Coordination
Member A's `assignAgent`, `addMission` and `setAgentStatus` now also write history rows. Their behavior and refusals are unchanged; their tests were not modified.

## Tests
Written first and committed failing, then made to pass:
- `AssignmentRecordTest`, `SqliteContentServiceHistoryTest`, `ContentTextHistoryTest`, `HttpWebAgentHistoryTest`, and additions to `ContentMenuRelatedAndSearchTest` and `ContentControllerTest` for feature h.
- `PortraitStoreTest`, `SqliteContentServicePortraitTest`, `WebMultipartDataTest`, `WebCsrfTest`, `HtmlViewPortraitTest`, `HttpWebPortraitSqliteTest`, and a `ContentControllerTest` addition for feature i.

Known gap: an upload larger than the request limit (2 MB plus 16 KB) answers 413, but this is not exercised over HTTP because the client sees the connection reset. The 2 MB rule itself is tested through `PortraitStore` and over HTTP with an image just over 2 MB.

## Diagrams
`SystemClasses`, `DatabaseERD` and `WebWireframes` each gained a Member D page and were regenerated with `node docs/render-diagrams.cjs`. The type index page now uses four columns so the longer lists do not overlap.

## Verification
December 6, 2026, on branch hw8-member-d at d83a5ad.

`./gradlew clean build` passed: 855 tests, no failures, errors or skipped tests. JaCoCo reported 527 of 527 methods covered, so the per-class 100% method gate passed. The executable jar built.

## System test (Jack)
Run from a scratch copy of the project with its own empty `data/` folder, so the real database and credentials were not touched. A fresh admin account and a standard user named reader were created in the terminal.

As administrator:
- Agent #1 shows its uploaded portrait under the heading and a "mission history" row listing all nine of its missions as "date to present", each linked. This matches the missions row, which is the startup backfill from the sample data.
- Edit record and Upload portrait appear for the administrator.

As the standard user:
- The portrait and mission history show on the agent page; Edit record and Upload portrait do not.
- Opening `/portrait/new?agent_id=2` directly shows the administrator-required page.
- An agent with no portrait shows no image. `/portrait?id=2` and `/portrait?id=abc` return their error pages, and a signed-out visit to `/portrait?id=1` goes to the login page. All behaved as specified.
