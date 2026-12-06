# Homework 8 - Member D - Week 1
Owner: Jack. Features: h (agent mission history) and i (portrait upload).

## Code review findings (from reading main at b042f09)
| ID | Priority | Finding | Acceptance |
| D1 | P0 | mission_agents holds only current assignments and setAgentStatus deletes rows, so past assignments vanish | New table agent_mission_history; an entry opens when an assignment is added and ends when it is removed; agent page lists all |
| D2 | P0 | No image storage; CSP blocks images; WebFormData cannot parse multipart | PortraitStore on disk, multipart parser, img-src 'self', admin-only upload with CSRF |
| D3 | P1 | CSRF code is copied in WebEditingHandler and WebMessageHandler | New WebCsrf used by the new handler (others may migrate later by team decision) |
| D4 | P1 | History line formatting would be duplicated by terminal and web | One ContentText.history used by both |

## Design decisions
- History is its own table, not a flag on mission_agents. mission_agents stays "current".
- Assignment history rows are written by SqliteContentService inside the same transaction as the assignment change.
- Rows that exist before the table does (and seed data) are backfilled on startup, dated by the mission's date.
- Deleting an agent or a mission removes their history (ON DELETE CASCADE).
- Portrait bytes live in data/portraits/<uuid>.png|jpg; the agents.portrait column holds only the generated file name.
- Only PNG and JPEG, up to 2 MB, decided by the file's first bytes, never by the browser's file name or type.